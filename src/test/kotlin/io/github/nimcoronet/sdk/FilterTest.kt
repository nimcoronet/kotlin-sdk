package io.github.nimcoronet.sdk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Date

class FilterTest {
    private val pb = Coronet("http://127.0.0.1")

    @Test
    fun `returns raw filter when params empty`() {
        assertEquals("title = 'x'", pb.filter("title = 'x'"))
        assertEquals("title = 'x'", pb.filter("title = 'x'", emptyMap()))
    }

    @Test
    fun `string values are quoted and single quotes escaped`() {
        assertEquals("title = 'example'", pb.filter("title = {:title}", mapOf("title" to "example")))
        assertEquals(
            "title = 'test\\'1'",
            pb.filter("title = {:title}", mapOf("title" to "test'1")),
        )
        // JS SDK only escapes single quotes, not backslashes
        assertEquals(
            "title = 'a\\b'",
            pb.filter("title = {:title}", mapOf("title" to "a\\b")),
        )
        assertEquals("title = ''", pb.filter("title = {:title}", mapOf("title" to "")))
    }

    @Test
    fun `number and boolean values are unquoted`() {
        assertEquals("count = 123", pb.filter("count = {:v}", mapOf("v" to 123)))
        assertEquals("count = -10", pb.filter("count = {:v}", mapOf("v" to -10)))
        assertEquals("count = 1.5", pb.filter("count = {:v}", mapOf("v" to 1.5)))
        assertEquals("count = 1", pb.filter("count = {:v}", mapOf("v" to 1.0)))
        assertEquals("active = true", pb.filter("active = {:v}", mapOf("v" to true)))
        assertEquals("active = false", pb.filter("active = {:v}", mapOf("v" to false)))
    }

    @Test
    fun `null values become null literal`() {
        assertEquals("deleted = null", pb.filter("deleted = {:v}", mapOf("v" to null)))
    }

    @Test
    fun `dates use PocketBase datetime format`() {
        assertEquals(
            "created > '1970-01-01 00:00:00.000Z'",
            pb.filter("created > {:d}", mapOf("d" to Date(0))),
        )
        assertEquals(
            "created > '2023-05-06 07:08:09.123Z'",
            pb.filter("created > {:d}", mapOf("d" to Date(1683356889123L))),
        )
    }

    @Test
    fun `objects and arrays are JSON encoded in single quotes with escaped quotes`() {
        assertEquals(
            "tags = '[1,2]'",
            pb.filter("tags = {:v}", mapOf("v" to listOf(1, 2))),
        )
        assertEquals(
            "data = '{\"a\":1}'",
            pb.filter("data = {:v}", mapOf("v" to mapOf("a" to 1))),
        )
        assertEquals(
            "data = '{\"a\":\"b\\'c\"}'",
            pb.filter("data = {:v}", mapOf("v" to mapOf("a" to "b'c"))),
        )
    }

    @Test
    fun `replaces all occurrences and leaves unknown placeholders`() {
        assertEquals(
            "title = 'x' || other = 'x'",
            pb.filter("title = {:q} || other = {:q}", mapOf("q" to "x")),
        )
        assertEquals(
            "title = 'x' && other = {:missing}",
            pb.filter("title = {:q} && other = {:missing}", mapOf("q" to "x")),
        )
        assertEquals(
            "a = 1 && b = 'two' && c = null && d = true",
            pb.filter(
                "a = {:a} && b = {:b} && c = {:c} && d = {:d}",
                linkedMapOf("a" to 1, "b" to "two", "c" to null, "d" to true),
            ),
        )
    }

    @Test
    fun `placeholder keys with punctuation are replaced literally`() {
        assertEquals(
            "a = 'x'",
            pb.filter("a = {:user.id}", mapOf("user.id" to "x")),
        )
        assertEquals(
            "a = 1",
            pb.filter("a = {:a+b}", mapOf("a+b" to 1)),
        )
    }
}
