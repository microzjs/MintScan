package com.mint.scan.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val category: String = "GENERAL",
    val createdAt: Long,
    val updatedAt: Long,
    val pageCount: Int = 0,
    val coverPath: String? = null,
    val ocrSummary: String = ""
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("documentId")]
)
data class PageEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val pageIndex: Int,
    val originalPath: String,
    val processedPath: String?,
    val originalWidth: Int,
    val originalHeight: Int,
    val processedWidth: Int = 0,
    val processedHeight: Int = 0,
    val quadSerialized: String,
    val filterName: String,
    val a4LayoutMode: String = "SMART_A4",
    val trimBorders: Boolean = true,
    val rotationDegrees: Int = 0,
    val detectionConfidence: Float = 0f,
    val ocrText: String = "",
    val status: String = "PROCESSING"
)
