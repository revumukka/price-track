package com.revanthmukka.pricetrack.ui.common

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Reads user-picked documents (Storage Access Framework) without leaking a Context into ViewModels. */
@Singleton
class DocumentReader
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    suspend fun readText(
      uri: Uri,
      maxBytes: Int = 25 * 1024 * 1024,
    ): String =
      withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the selected file.")
        stream.use { input ->
          val out = java.io.ByteArrayOutputStream()
          val buffer = ByteArray(64 * 1024)
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > maxBytes) throw IOException("That file is too large to be a receipts export.")
          }
          out.toString(Charsets.UTF_8.name())
        }
      }

    suspend fun writeText(
      uri: Uri,
      text: String,
    ) = withContext(Dispatchers.IO) {
      val stream = context.contentResolver.openOutputStream(uri) ?: throw IOException("Couldn't write the file.")
      stream.use { it.write(text.toByteArray()) }
    }

    fun asset(name: String): String = context.assets.open(name).bufferedReader().use { it.readText() }
  }
