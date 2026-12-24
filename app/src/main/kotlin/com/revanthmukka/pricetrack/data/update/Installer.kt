package com.revanthmukka.pricetrack.data.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.IntentCompat
import com.revanthmukka.pricetrack.domain.update.ArchiveFacts
import com.revanthmukka.pricetrack.domain.update.AutoInstallPolicy
import com.revanthmukka.pricetrack.domain.update.ConfirmRoute
import com.revanthmukka.pricetrack.domain.update.InstalledFacts
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Reads package name, versionCode and signing certificates from an APK file and from the installed app. */
@Singleton
class PackageFactsReader
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    fun installed(): InstalledFacts {
      val pm = context.packageManager
      val info = packageInfo(pm, context.packageName)
      return InstalledFacts(context.packageName, info.longVersionCode, signers(info))
    }

    fun archive(file: File): ArchiveFacts? {
      val pm = context.packageManager
      val info =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
          pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: return null
      return ArchiveFacts(info.packageName, info.longVersionCode, signers(info))
    }

    private fun packageInfo(
      pm: PackageManager,
      name: String,
    ): PackageInfo =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
      } else {
        pm.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
      }

    /**
     * The current signing certificates. With several signers every one counts (apkContentsSigners);
     * with one signer, apkContentsSigners is that signer. Past certificates from key rotation are
     * deliberately not accepted as "the same key".
     */
    private fun signers(info: PackageInfo): Set<String> {
      val signing = info.signingInfo ?: return emptySet()
      val certs: Array<Signature> = signing.apkContentsSigners ?: emptyArray()
      return certs.map { sha256(it.toByteArray()) }.toSet()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
  }

/** Outcome of an install session, reported back to the update screen. */
sealed interface InstallOutcome {
  data object Success : InstallOutcome

  data class Failure(
    val message: String,
  ) : InstallOutcome
}

/**
 * Installs a verified APK with the PackageInstaller session API. The system shows its own
 * confirmation unless Price Track installed the current version itself (Android 12+), and the
 * session doesn't request update ownership, so Komi Store can keep updating the app too.
 */
@Singleton
class ApkInstaller
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Who installed the current version (Price Track itself after its first in-app update, or Komi, a browser...). */
    fun installerOfRecord(): String? =
      runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
          @Suppress("DEPRECATION")
          pm.getInstallerPackageName(context.packageName)
        }
      }.getOrNull()

    fun installerIsSelf(): Boolean = installerOfRecord() == context.packageName

    @SuppressLint("RequestInstallPackagesPolicy")
    suspend fun install(
      file: File,
      automatic: Boolean = false,
      version: String = "",
    ) =
      withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params =
          PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            // Update ownership is not requested (the default), so Komi Store can keep updating the app too.
          }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
          file.inputStream().use { input ->
            session.openWrite("price-track.apk", 0, file.length()).use { out ->
              input.copyTo(out, BUFFER)
              session.fsync(out)
            }
          }
          val status =
            Intent(context, UpdateInstallReceiver::class.java)
              .setAction(ACTION_STATUS)
              .setPackage(context.packageName)
              .putExtra(EXTRA_AUTOMATIC, automatic)
              .putExtra(EXTRA_VERSION, version)
          // The installer fills in status extras, so this PendingIntent must be mutable.
          val pending =
            PendingIntent.getBroadcast(context, sessionId, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
          session.commit(pending.intentSender)
        }
      }

    companion object {
      const val ACTION_STATUS = "com.revanthmukka.pricetrack.UPDATE_INSTALL_STATUS"
      const val EXTRA_AUTOMATIC = "automatic"
      const val EXTRA_VERSION = "version"
      private const val BUFFER = 64 * 1024
    }
  }

/** Receives the install session status: asks the user to confirm, or reports success or failure. */
@AndroidEntryPoint
class UpdateInstallReceiver : BroadcastReceiver() {
  @Inject lateinit var updates: UpdateRepository

  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    if (intent.action != ApkInstaller.ACTION_STATUS) return
    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        val automatic = intent.getBooleanExtra(ApkInstaller.EXTRA_AUTOMATIC, false)
        updates.onUserActionRequired()
        when (AutoInstallPolicy.onUserActionRequired(automatic)) {
          // Never pops up over what the user is doing: one tap on the notification is the system prompt.
          ConfirmRoute.NOTIFY -> updates.notifyReady(intent.getStringExtra(ApkInstaller.EXTRA_VERSION).orEmpty(), confirm)
          ConfirmRoute.SHOW_NOW -> {
            if (confirm != null) {
              confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              runCatching { context.startActivity(confirm) }
                .onFailure { updates.onInstallOutcome(InstallOutcome.Failure("Couldn't open the install confirmation.")) }
            }
            updates.onConfirmationShown()
          }
        }
      }
      PackageInstaller.STATUS_SUCCESS -> updates.onInstallOutcome(InstallOutcome.Success)
      else -> {
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val text =
          when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "The update conflicts with the installed app."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This phone can't install the update."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install the update."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installing was blocked on this phone."
            else ->
              if (message?.contains("VERIFICATION", ignoreCase = true) == true) {
                // Play Protect (or another verifier) stopped it; trying again usually works.
                context.getString(com.revanthmukka.pricetrack.R.string.update_verification_blocked)
              } else {
                "The update couldn't be installed" + (message?.let { " ($it)" } ?: "") + "."
              }
          }
        updates.onInstallOutcome(InstallOutcome.Failure(text))
      }
    }
  }
}

/**
 * Runs in the new version right after it replaced the old one. When Price Track's own updater
 * installed it while the app wasn't open, a quiet notification says so (it can't reopen itself).
 */
@AndroidEntryPoint
class UpdatedReceiver : BroadcastReceiver() {
  @Inject lateinit var updates: UpdateRepository

  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    updates.onPackageReplaced()
  }
}
