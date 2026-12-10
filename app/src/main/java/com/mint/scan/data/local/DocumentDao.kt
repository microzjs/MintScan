package com.mint.scan.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query(
        """
        SELECT * FROM documents
        WHERE (:category = 'ALL' OR category = :category)
          AND (:query = '' OR title LIKE '%' || :query || '%' OR ocrSummary LIKE '%' || :query || '%')
        ORDER BY updatedAt DESC
        """
    )
    fun observeFilteredDocuments(category: String, query: String): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    suspend fun getDocumentById(documentId: String): DocumentEntity?

    /**
     * 注意：严禁对父表 documents 使用 OnConflictStrategy.REPLACE！
     * SQLite 的 REPLACE 会先 DELETE 再 INSERT，从而触发 pages 表 ON DELETE CASCADE 级联清空全部页面。
     * 使用 @Upsert 会先 INSERT，冲突时安全执行 UPDATE，不会触发级联删除。
     */
    @Upsert
    suspend fun upsertDocument(document: DocumentEntity)

    @Update
    suspend fun updateDocument(document: DocumentEntity)

    @Query("DELETE FROM documents WHERE id = :documentId")
    suspend fun deleteDocumentById(documentId: String)

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    fun observePages(documentId: String): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    suspend fun getPages(documentId: String): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId LIMIT 1")
    suspend fun getPageById(pageId: String): PageEntity?

    @Upsert
    suspend fun upsertPage(page: PageEntity)

    @Upsert
    suspend fun upsertPages(pages: List<PageEntity>)

    @Update
    suspend fun updatePage(page: PageEntity)

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deletePageById(pageId: String)

    @Transaction
    suspend fun refreshDocumentSummary(documentId: String, now: Long) {
        val doc = getDocumentById(documentId) ?: return
        val pages = getPages(documentId)
        val cover = pages.firstOrNull()?.let { it.processedPath ?: it.originalPath }
        val combinedOcr = pages
            .map { it.ocrText.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(4000)
        updateDocument(
            doc.copy(
                pageCount = pages.size,
                coverPath = cover,
                ocrSummary = combinedOcr,
                updatedAt = now
            )
        )
    }
}
