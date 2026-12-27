package io.legado.app.study

import android.content.ContentResolver
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.util.UUID

/** Scan only direct children of the read-only tree the user chose. */
internal class ScriptFolder(private val resolver: ContentResolver, private val cache: SharedPreferences) {
    companion object {
        fun read(resolver: ContentResolver, uri: Uri): String {
            return checkNotNull(resolver.openInputStream(uri)).bufferedReader().use { reader ->
                val buf = CharArray(8192)
                val out = StringBuilder()
                while (true) {
                    val len = reader.read(buf)
                    if (len < 0) break
                    require(out.length + len <= 500000) { "剧本超过 50 万字符，请拆分" }
                    out.append(buf, 0, len)
                }
                out.toString()
            }
        }
    }

    fun scan(tree: Uri, accept: (String) -> Boolean): String {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE)
        var imported = 0
        var failed = 0
        val updates = cache.edit()
        checkNotNull(resolver.query(children, columns, null, null, null)).use { rows ->
            while (rows.moveToNext()) {
                if (Thread.currentThread().isInterrupted) break
                val name = rows.getString(1) ?: continue
                if (rows.getString(4) == Document.MIME_TYPE_DIR ||
                    !(name.endsWith(".md", true) || name.endsWith(".txt", true))) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                val size = rows.getLong(2)
                val modified = rows.getLong(3)
                val key = UUID.nameUUIDFromBytes(uri.toString().toByteArray()).toString()
                val stamp = "$modified/$size"
                if (size > 0 && modified > 0 && cache.getString(key, null) == stamp) continue
                try {
                    if (size > 2000000) { failed++; continue }
                    val source = read(resolver, uri)
                    if (source.contains("幕") && source.contains("ID", true) && accept(source)) imported++
                    if (modified > 0 && size > 0) updates.putString(key, stamp)
                } catch (e: SecurityException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                }
            }
        }
        updates.apply()
        return "新增 $imported 部" + if (failed > 0) " · $failed 个文件未导入，可尝试手动导入" else ""
    }
}
