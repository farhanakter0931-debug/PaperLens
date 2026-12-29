package com.paperlens.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.paperlens.app.data.model.ChatMessage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.PaperAnalysis
import com.paperlens.app.data.model.PaperDocument
import com.paperlens.app.data.pdf.PdfTextIndexer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Persists uploaded PDF files, extracted page text/word bounding-box indexes,
 * AI summaries, and Q&A history in app-private internal storage.
 */
class PaperStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val papersDir: File
        get() = File(context.filesDir, "papers").apply { mkdirs() }

    fun pdfFileFor(paperId: String): File = File(papersDir, "$paperId.pdf")
    private fun metaFileFor(paperId: String): File = File(papersDir, "$paperId.meta.json")
    private fun indexFileFor(paperId: String): File = File(papersDir, "$paperId.index.json")

    suspend fun importPdf(uri: Uri): PaperDocument = withContext(Dispatchers.IO) {
        val paperId = UUID.randomUUID().toString()
        val displayName = resolveDisplayName(uri) ?: "research-paper.pdf"
        val destPdf = pdfFileFor(paperId)

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open the selected PDF file.")

        inputStream.use { input ->
            destPdf.outputStream().use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        }

        if (!destPdf.exists() || destPdf.length() == 0L) {
            destPdf.delete()
            throw IllegalStateException("The selected PDF file appears to be empty.")
        }

        val indexed = try {
            PdfTextIndexer.indexPdf(paperId, destPdf)
        } catch (e: Exception) {
            destPdf.delete()
            throw IllegalStateException("Failed to read PDF: ${e.message ?: "invalid or encrypted PDF"}", e)
        }

        val now = System.currentTimeMillis()
        val doc = PaperDocument(
            id = paperId,
            fileName = displayName,
            title = PdfTextIndexer.guessTitle(indexed, displayName),
            pageCount = indexed.pages.size,
            wordCount = indexed.totalWords,
            fileSizeBytes = destPdf.length(),
            addedAtMillis = now,
            lastOpenedAtMillis = now,
            analysis = null,
            messages = emptyList()
        )

        saveIndex(indexed)
        saveDocument(doc)
        doc
    }

    suspend fun listDocuments(): List<PaperDocument> = withContext(Dispatchers.IO) {
        papersDir.listFiles { file -> file.name.endsWith(".meta.json") }
            ?.mapNotNull { file ->
                try {
                    json.decodeFromString<PaperDocument>(file.readText())
                } catch (_: Exception) {
                    null
                }
            }
            ?.sortedByDescending { it.lastOpenedAtMillis }
            ?: emptyList()
    }

    suspend fun getDocument(paperId: String): PaperDocument? = withContext(Dispatchers.IO) {
        val file = metaFileFor(paperId)
        if (!file.exists()) return@withContext null
        try {
            json.decodeFromString<PaperDocument>(file.readText())
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadIndex(paperId: String): IndexedPaper? = withContext(Dispatchers.IO) {
        val file = indexFileFor(paperId)
        if (file.exists()) {
            try {
                return@withContext json.decodeFromString<IndexedPaper>(file.readText())
            } catch (_: Exception) {
            }
        }
        val pdfFile = pdfFileFor(paperId)
        if (!pdfFile.exists()) return@withContext null
        val rebuilt = PdfTextIndexer.indexPdf(paperId, pdfFile)
        saveIndex(rebuilt)
        rebuilt
    }

    suspend fun saveDocument(doc: PaperDocument) = withContext(Dispatchers.IO) {
        val target = metaFileFor(doc.id)
        val tmp = File(papersDir, "${doc.id}.meta.json.tmp")
        tmp.writeText(json.encodeToString(doc))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun saveIndex(indexed: IndexedPaper) {
        val target = indexFileFor(indexed.paperId)
        val tmp = File(papersDir, "${indexed.paperId}.index.json.tmp")
        tmp.writeText(json.encodeToString(indexed))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    suspend fun updateAnalysis(paperId: String, analysis: PaperAnalysis): PaperDocument? {
        val existing = getDocument(paperId) ?: return null
        val updated = existing.copy(
            title = analysis.title.ifBlank { existing.title },
            analysis = analysis,
            lastOpenedAtMillis = System.currentTimeMillis()
        )
        saveDocument(updated)
        return updated
    }

    suspend fun updateMessages(paperId: String, messages: List<ChatMessage>): PaperDocument? {
        val existing = getDocument(paperId) ?: return null
        val updated = existing.copy(
            messages = messages,
            lastOpenedAtMillis = System.currentTimeMillis()
        )
        saveDocument(updated)
        return updated
    }

    suspend fun touchLastOpened(paperId: String) {
        val existing = getDocument(paperId) ?: return
        saveDocument(existing.copy(lastOpenedAtMillis = System.currentTimeMillis()))
    }

    suspend fun deletePaper(paperId: String) = withContext(Dispatchers.IO) {
        pdfFileFor(paperId).delete()
        metaFileFor(paperId).delete()
        indexFileFor(paperId).delete()
    }

    suspend fun totalStorageBytes(): Long = withContext(Dispatchers.IO) {
        papersDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
                ?: uri.lastPathSegment?.substringAfterLast('/')
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }
}
