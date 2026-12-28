package dev.foliozero.storage

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Room-Schema (Phase 1): Dokumente, Seiten, Korrektur-Versionen.
 *
 * Korrekturen werden als append-only Versionen pro Layer gespeichert
 * (diplomatisch vs. normalisiert) — nie destruktiv überschrieben,
 * damit Undo/Redo und ein Audit der Edits möglich bleiben.
 * Engine-Ergebnisse (Regionen/Zeilen) landen als JSON-Text in
 * `PageEntity.resultJson` (Serialisierung in der App-Schicht; Room bleibt
 * bewusst schemaarm, bis die Export-/Editor-Anforderungen stabil sind).
 */

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

@Entity(
    tableName = "pages",
    indices = [Index(value = ["documentId"])],
)
data class PageEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val position: Int,
    val imagePath: String?,
    val imageWidth: Int,
    val imageHeight: Int,
    /** Letztes Engine-Ergebnis als JSON (EngineId + Regionen/Zeilen). */
    val resultJson: String?,
    val engineId: String?,
)

@Entity(
    tableName = "corrections",
    indices = [Index(value = ["pageId", "layer"])],
)
data class CorrectionEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val pageId: String,
    /** "DIPLOMATIC" | "NORMALIZED" (TextLayer.name). */
    val layer: String,
    val text: String,
    val createdAtMillis: Long,
)

@Dao
interface FolioDao {
    @Query("SELECT * FROM documents ORDER BY updatedAtMillis DESC")
    fun observeDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun document(id: String): DocumentEntity?

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY position ASC")
    fun observePages(documentId: String): Flow<List<PageEntity>>

    @Query(
        "SELECT text FROM corrections WHERE pageId = :pageId AND layer = :layer " +
            "ORDER BY seq DESC LIMIT 1",
    )
    suspend fun latestCorrection(pageId: String, layer: String): String?

    @Query(
        "SELECT text FROM corrections WHERE pageId = :pageId AND layer = :layer ORDER BY seq ASC",
    )
    fun observeCorrectionHistory(pageId: String, layer: String): Flow<List<String>>

    @Query(
        "INSERT INTO corrections (pageId, layer, text, createdAtMillis) VALUES (:pageId, :layer, :text, :createdAtMillis)"
    )
    suspend fun appendCorrection(
        pageId: String,
        layer: String,
        text: String,
        createdAtMillis: Long,
    ): Long

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteDocument(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPages(pages: List<PageEntity>)

    @Query("DELETE FROM pages WHERE documentId = :documentId")
    suspend fun deletePagesOf(documentId: String)
}

@Database(
    entities = [DocumentEntity::class, PageEntity::class, CorrectionEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class FolioDatabase : RoomDatabase() {
    abstract fun dao(): FolioDao
}
