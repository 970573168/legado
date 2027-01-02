package io.legado.app.data

import androidx.room.*

@Entity(tableName = "study_entries")
data class StudyEntry(
    @PrimaryKey val bookKey: String,
    val title: String,
    val source: String,
    val checkpoint: String,
    val position: String,
    val updated: Long
)

data class StudySummary(val bookKey: String, val title: String, val position: String)

@Entity(tableName = "study_words", primaryKeys = ["bookKey", "scene", "line", "term"])
data class StudyWord(
    val bookKey: String, val scene: String, val line: String, val term: String,
    val title: String, val speaker: String, val english: String, val chinese: String,
    val updated: Long
)

@Dao
interface StudyDao {
    @Query("SELECT bookKey,title,position FROM study_entries ORDER BY updated DESC")
    fun shelf(): List<StudySummary>

    @Query("SELECT EXISTS(SELECT 1 FROM study_entries WHERE source=:source)")
    fun hasSource(source: String): Boolean

    @Query("SELECT * FROM study_entries WHERE bookKey=:key")
    fun load(key: String): StudyEntry?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(entry: StudyEntry)

    @Query("UPDATE study_entries SET checkpoint=:next,position=:label,updated=:time WHERE bookKey=:key AND checkpoint=:old")
    fun advance(key: String, old: String, next: String, label: String, time: Long): Int

    @Query("UPDATE study_entries SET position=:label,updated=:time WHERE bookKey=:key AND checkpoint=:checkpoint")
    fun markOpened(key: String, checkpoint: String, label: String, time: Long): Int

    @Query("UPDATE study_entries SET source=:source,title=:title,checkpoint=:next,position=:label,updated=:time WHERE bookKey=:key AND checkpoint=:old AND title=:oldTitle")
    fun editText(key: String, old: String, oldTitle: String, source: String, title: String, next: String, label: String, time: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun remember(word: StudyWord)

    @Query("SELECT term FROM study_words GROUP BY term COLLATE NOCASE ORDER BY MAX(updated) DESC LIMIT 100")
    fun recent(): List<String>
}
