package neth.iecal.curbox.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Holds the craving-session migration and the entity the code writes through against each other.
 *
 * A real migration can only be run against SQLite, which needs an instrumented device, and this
 * project runs every test on the JVM with no emulator step. So this reads the two declarations that
 * can drift apart on a desk instead of on his phone: the table the migration creates and the entity
 * Room reads and writes. If a field is added to one and not the other, this fails here rather than
 * with a crash on the first insert after an update.
 *
 * Room's own annotations are not readable at runtime: they are kept in the class file for the
 * annotation processor but are not retained for reflection, so asking the compiled class for
 * `@Entity` or `@PrimaryKey` returns nothing and proves nothing. The declarations are therefore read
 * as source, which is what the migration has to agree with anyway.
 */
class CravingSessionsMigrationTest {

    private val sql: String = AppDatabase.CRAVING_SESSIONS_TABLE_SQL

    private fun source(path: String): String {
        val file = java.io.File(path)
        // A unit test runs with the app module as its working directory. When it does not, the file
        // check below is skipped rather than passed: an absent file must never read as agreement.
        if (!file.isFile) return ""
        return file.readText()
    }

    private val entitySource: String
        get() = source("src/main/java/neth/iecal/curbox/data/db/CravingSessionEntity.kt")

    private val databaseSource: String
        get() = source("src/main/java/neth/iecal/curbox/data/db/AppDatabase.kt")

    /** The columns the migration creates, in declaration order, name to full line. */
    private val declaredColumns: Map<String, String>
        get() = sql.substringAfter('(').substringBeforeLast(')')
            .split(',')
            .map { it.trim() }
            .filter { it.startsWith("`") }
            .associate { line -> line.substringAfter('`').substringBefore('`') to line }

    @Test
    fun theDatabaseIsAtTheVersionTheMigrationEndsOn() {
        val text = databaseSource
        assertTrue("AppDatabase.kt has to be readable for this check to mean anything", text.isNotEmpty())
        val version = Regex("""version\s*=\s*(\d+)\s*,""").find(text)?.groupValues?.get(1)?.toInt()
        assertTrue("AppDatabase.kt has to declare a version for this check to mean anything", version != null)
        val declared = version!!
        assertTrue(
            "the craving table arrives with version 11",
            Regex("""Migration\(\s*10\s*,\s*11\s*\)""").containsMatchIn(text)
        )
        assertTrue(
            "the last step has to land on the declared version, $version, or an upgrade stalls one short",
            Regex("""Migration\(\s*${declared - 1}\s*,\s*$declared\s*\)""").containsMatchIn(text)
        )
    }

    @Test
    fun theMigrationCreatesTheTableTheEntityNames() {
        val text = entitySource
        assertTrue("CravingSessionEntity.kt has to be readable for this check to mean anything", text.isNotEmpty())
        val table = Regex("""@Entity\(\s*tableName\s*=\s*"([^"]+)"""")
            .find(text)?.groupValues?.get(1)
        assertTrue("the entity has to declare its table name", table != null)
        assertTrue(
            "the migration has to create the table the entity reads: $table",
            sql.contains("CREATE TABLE IF NOT EXISTS `$table`")
        )
    }

    @Test
    fun everyColumnOfTheEntityIsInTheMigration() {
        val text = entitySource
        assertTrue("CravingSessionEntity.kt has to be readable for this check to mean anything", text.isNotEmpty())
        val body = text.substringAfter('(').substringBefore(") {")

        // `val name: Type` for each constructor property, skipping the companion's constants.
        val expected = LinkedHashMap<String, String>()
        for (match in Regex("""^\s*val\s+(\w+)\s*:\s*([\w<>?]+)""", RegexOption.MULTILINE).findAll(body)) {
            val column = match.groupValues[1]
            expected[column] = when (match.groupValues[2]) {
                "Int", "Long" -> "INTEGER"
                "String" -> "TEXT"
                else -> error("a craving column of type ${match.groupValues[2]} needs a case here")
            }
        }
        assertTrue("the entity has to declare at least one column", expected.isNotEmpty())

        assertEquals(
            "the migration and the entity have to carry the same columns",
            expected.keys.sorted(),
            declaredColumns.keys.sorted()
        )
        expected.forEach { (column, type) ->
            assertTrue(
                "column $column should be $type in the migration, got: ${declaredColumns[column]}",
                declaredColumns.getValue(column).contains(type)
            )
        }
    }

    @Test
    fun theIdIsTheAutoGeneratedPrimaryKey() {
        val text = entitySource
        assertTrue("CravingSessionEntity.kt has to be readable for this check to mean anything", text.isNotEmpty())
        assertTrue(
            "the id is the auto-generated primary key",
            Regex("""@PrimaryKey\(\s*autoGenerate\s*=\s*true\s*\)\s*val\s+id\s*:\s*Int""")
                .containsMatchIn(text)
        )
        assertTrue(
            "the migration has to auto-generate the id it inserts without",
            sql.contains("`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL")
        )
    }

    @Test
    fun theMigrationIsRegisteredSoAnUpgradeRunsIt() {
        // Room refuses to open a database whose stored version is older than the class unless a
        // migration path exists; with fallbackToDestructiveMigration that refusal would silently
        // empty the database instead.
        val text = databaseSource
        assertTrue("AppDatabase.kt has to be readable for this check to mean anything", text.isNotEmpty())
        val version = Regex("""version\s*=\s*(\d+)\s*,""").find(text)?.groupValues?.get(1)?.toInt()
        assertTrue("AppDatabase.kt has to declare a version for this check to mean anything", version != null)
        val declared = version!!
        assertTrue(
            "the newest migration has to be handed to addMigrations, MIGRATION_${declared - 1}_$declared",
            text.contains("addMigrations(") && text.contains("MIGRATION_${declared - 1}_$declared)")
        )
    }
}
