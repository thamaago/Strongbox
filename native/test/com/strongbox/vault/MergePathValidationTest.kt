package com.strongbox.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MergePathValidationTest {

    @Test
    fun rejectsTraversalAndOutsidePaths() {
        val dir = Files.createTempDirectory("strongbox-merge-test").toFile()
        val outside = File(dir.parentFile, "evil.db").apply { writeText("x") }
        try {
            // Path traversal
            try {
                NativeMergeEngine.validateStagedFile(dir, File(dir, "../evil.db"))
                fail("Expected SecurityException for traversal path")
            } catch (_: SecurityException) {
            }

            // Different filename inside merge dir
            val wrongName = File(dir, "other.db").apply { writeText("x") }
            try {
                NativeMergeEngine.validateStagedFile(dir, wrongName)
                fail("Expected SecurityException for unexpected filename")
            } catch (_: SecurityException) {
            }

            // Valid filename, missing file
            try {
                NativeMergeEngine.validateStagedFile(dir, File(dir, "remote.db"))
                fail("Expected IllegalArgumentException for missing staged file")
            } catch (_: IllegalArgumentException) {
            }

            // Valid filename, present file
            val valid = File(dir, "remote.db").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val resolved = NativeMergeEngine.validateStagedFile(dir, valid)
            assertEquals(valid.canonicalPath, resolved.canonicalPath)
        } finally {
            outside.delete()
            dir.deleteRecursively()
        }
    }
}
