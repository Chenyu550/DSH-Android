package io.github.jackwener.dsh.core.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every shipped translation (values-xx/strings*.xml) must carry the same translatable keys and
 * format placeholders as default values/, and non-CJK locales must not leak Chinese characters.
 */
class StringsParityTest {
    private val res = File("src/main/res")
    private val placeholderRegex = Regex("""%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z]""")
    private val cjkRegex = Regex("""[\u4E00-\u9FFF]""")

    private fun readStrings(dir: File): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance()
        val out = linkedMapOf<String, String>()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml") }
            .orEmpty().sortedBy { it.name }
        for (file in files) {
            val doc = factory.newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                if (el.getAttribute("translatable") == "false") continue
                val name = el.getAttribute("name")
                out[name] = el.textContent ?: ""
            }
        }
        return out
    }

    private fun placeholders(text: String): List<String> =
        placeholderRegex.findAll(text.replace("%%", "")).map { it.value }.sorted().toList()

    private fun isCjkLocale(dirName: String): Boolean {
        val tag = dirName.removePrefix("values-").lowercase()
        return tag.startsWith("zh") || tag.startsWith("b+zh") ||
            tag.startsWith("ja") || tag.startsWith("b+ja") ||
            tag.startsWith("ko") || tag.startsWith("b+ko")
    }

    @Test fun translatedStringsMatchDefaultKeysPlaceholdersAndScript() {
        val baseDir = File(res, "values")
        assertTrue("run from the app module: ${baseDir.absolutePath}", baseDir.isDirectory)
        val base = readStrings(baseDir)
        assertTrue("default values/ must define strings", base.isNotEmpty())

        val localeDirs = res.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").exists() }
            .sortedBy { it.name }
        assertTrue("expected translated values-* dirs", localeDirs.isNotEmpty())

        for (dir in localeDirs) {
            val translated = readStrings(dir)
            val missing = (base.keys - translated.keys).sorted()
            val extra = (translated.keys - base.keys).sorted()
            assertEquals("${dir.name}: missing string keys vs values/", emptyList<String>(), missing)
            assertEquals("${dir.name}: extra string keys not in values/", emptyList<String>(), extra)

            val badPlaceholders = base.keys.sorted().mapNotNull { key ->
                val want = placeholders(base.getValue(key))
                val got = placeholders(translated.getValue(key))
                if (want != got) "$key (values=$want, ${dir.name}=$got)" else null
            }
            assertEquals("${dir.name}: format placeholder mismatch", emptyList<String>(), badPlaceholders)

            if (!isCjkLocale(dir.name)) {
                val cjkHits = translated.entries
                    .filter { (_, v) -> cjkRegex.containsMatchIn(v) }
                    .map { (k, v) -> "$k=$v" }
                assertEquals("${dir.name}: untranslated CJK characters found", emptyList<String>(), cjkHits)
            }
        }
    }
}
