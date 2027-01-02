package com.cybernhl.voice2issue

import kotlin.test.Test
import kotlin.test.assertEquals

class TinyAsrEventsTest {
    @Test
    fun commitAndPartialAccumulate() {
        val acc = TinyAsrEventAccumulator()
        acc.apply("""[{"type":"partial","open":[{"text":"你好"}],"tail":[{"text":"世界"}]}]""")
        assertEquals("你好世界", acc.text)
        acc.apply("""[{"type":"commit","words":[{"text":"你好世界"}]},{"type":"partial","open":[{"text":"GitHub"}],"tail":[{"text":"Actions"}]}]""")
        assertEquals("你好世界GitHub Actions", acc.text)
    }

    @Test
    fun replaceAndGarbageAreSafe() {
        val acc = TinyAsrEventAccumulator()
        acc.apply("not json")
        assertEquals("", acc.text)
        acc.apply("""[{"type":"replace","words":[{"text":"重新"}]}]""")
        assertEquals("重新", acc.text)
    }
}
