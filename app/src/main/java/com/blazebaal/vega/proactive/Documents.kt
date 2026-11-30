package com.blazebaal.vega.proactive

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/**
 * Crea documenti e presentazioni come pagine HTML curate nella cartella Download/Vega
 * e le apre nel browser (da lì si possono condividere, stampare o salvare in PDF).
 */
object Documents {

    fun save(ctx: Context, title: String, html: String): Uri {
        val name = title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(60).ifBlank { "Documento" } + ".html"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/html")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Vega")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Non riesco a salvare il file")
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(html.toByteArray(Charsets.UTF_8)) }
        return uri
    }

    fun open(ctx: Context, uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "text/html")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
    }

    // ---------------- Markdown → HTML ----------------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun inline(s: String): String = esc(s)
        .replace(Regex("""\*\*(.+?)\*\*"""), "<strong>$1</strong>")
        .replace(Regex("""(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])"""), "<em>$1</em>")
        .replace(Regex("""`(.+?)`"""), "<code>$1</code>")

    private fun blocks(md: String): String {
        val out = StringBuilder()
        var inList = false
        var paragraph = StringBuilder()
        fun flushParagraph() {
            if (paragraph.isNotBlank()) out.append("<p>").append(inline(paragraph.toString().trim())).append("</p>\n")
            paragraph = StringBuilder()
        }
        fun closeList() {
            if (inList) out.append("</ul>\n")
            inList = false
        }
        for (raw in md.lines()) {
            val line = raw.trimEnd()
            val t = line.trim()
            when {
                t.isEmpty() -> { flushParagraph(); closeList() }
                t.startsWith("### ") -> { flushParagraph(); closeList(); out.append("<h3>").append(inline(t.drop(4))).append("</h3>\n") }
                t.startsWith("## ") -> { flushParagraph(); closeList(); out.append("<h2>").append(inline(t.drop(3))).append("</h2>\n") }
                t.startsWith("# ") -> { flushParagraph(); closeList(); out.append("<h1>").append(inline(t.drop(2))).append("</h1>\n") }
                t.startsWith("- ") || t.startsWith("* ") || Regex("^\\d+[.)] ").containsMatchIn(t) -> {
                    flushParagraph()
                    if (!inList) { out.append("<ul>\n"); inList = true }
                    val item = t.replaceFirst(Regex("^(?:[-*]|\\d+[.)])\\s+"), "")
                    out.append("<li>").append(inline(item)).append("</li>\n")
                }
                t.startsWith("> ") -> { flushParagraph(); closeList(); out.append("<blockquote>").append(inline(t.drop(2))).append("</blockquote>\n") }
                else -> paragraph.append(t).append(' ')
            }
        }
        flushParagraph()
        closeList()
        return out.toString()
    }

    fun documentHtml(title: String, markdown: String): String = """
<!DOCTYPE html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title>
<style>
:root{--bg:#0b0d14;--fg:#eef1fa;--dim:#a6adc2;--a:#46e8ff;--b:#9b6bff}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:17px/1.65 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
header{padding:56px 24px 32px;background:radial-gradient(120% 120% at 0% 0%,rgba(70,232,255,.18),transparent 60%),radial-gradient(120% 120% at 100% 0%,rgba(155,107,255,.2),transparent 60%)}
header small{letter-spacing:.2em;text-transform:uppercase;color:var(--a);font-size:12px}
header h1{font-size:34px;line-height:1.15;margin:12px 0 0;font-weight:600}
main{max-width:760px;margin:0 auto;padding:8px 24px 80px}
h1,h2,h3{line-height:1.25}h2{margin-top:40px;font-size:24px}h3{margin-top:28px;color:var(--a)}
ul{padding-left:22px}li{margin:6px 0}li::marker{color:var(--b)}
blockquote{margin:20px 0;padding:12px 18px;border-left:3px solid var(--b);color:var(--dim);background:rgba(255,255,255,.03);border-radius:0 12px 12px 0}
code{background:rgba(255,255,255,.08);padding:2px 6px;border-radius:6px}
footer{color:var(--dim);font-size:12px;text-align:center;padding:24px}
@media print{body{background:#fff;color:#111}header{background:none}h3{color:#333}}
</style></head><body>
<header><small>Vega</small><h1>${esc(title)}</h1></header>
<main>${blocks(markdown)}</main>
<footer>Creato da Vega</footer>
</body></html>
""".trimIndent()

    /** Presentazione: le slide sono separate da righe con "---". Si scorre col dito o con le frecce. */
    fun presentationHtml(title: String, markdown: String): String {
        val slides = markdown.split(Regex("(?m)^\\s*---\\s*$")).map { it.trim() }.filter { it.isNotEmpty() }
        val body = slides.mapIndexed { i, s ->
            val cls = if (i == 0) "slide cover" else "slide"
            "<section class=\"$cls\"><div class=\"inner\">${blocks(s)}</div><span class=\"num\">${i + 1} / ${slides.size}</span></section>"
        }.joinToString("\n")
        return """
<!DOCTYPE html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title>
<style>
:root{--bg:#07080f;--fg:#eef1fa;--dim:#a6adc2;--a:#46e8ff;--b:#9b6bff}
*{box-sizing:border-box}html,body{margin:0;height:100%;background:var(--bg);color:var(--fg);font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
.deck{height:100%;overflow-y:auto;scroll-snap-type:y mandatory}
.slide{position:relative;height:100vh;scroll-snap-align:start;display:flex;align-items:center;justify-content:center;padding:6vh 7vw;
background:radial-gradient(90% 70% at 10% 0%,rgba(70,232,255,.12),transparent 60%),radial-gradient(80% 70% at 100% 100%,rgba(155,107,255,.16),transparent 60%)}
.inner{max-width:1000px;width:100%}
.slide h1{font-size:clamp(30px,6vw,64px);line-height:1.05;margin:0 0 .4em;font-weight:650;
background:linear-gradient(90deg,#fff,var(--a) 60%,var(--b));-webkit-background-clip:text;background-clip:text;color:transparent}
.slide h2{font-size:clamp(22px,3.6vw,40px);margin:0 0 .5em}
.slide p,.slide li{font-size:clamp(16px,2.3vw,26px);line-height:1.5;color:#dfe3f0}
.slide ul{padding-left:1.1em}.slide li{margin:.35em 0}.slide li::marker{color:var(--a)}
.cover h1{font-size:clamp(36px,8vw,88px)}.cover p{color:var(--dim)}
.num{position:absolute;right:4vw;bottom:3vh;color:var(--dim);font-size:13px;letter-spacing:.15em}
blockquote{margin:1em 0;padding:.6em 1em;border-left:4px solid var(--b);color:var(--dim)}
@media print{.deck{overflow:visible}.slide{page-break-after:always;height:auto;min-height:100vh}}
</style></head><body><div class="deck" id="deck">
$body
</div><script>
const d=document.getElementById('deck');document.addEventListener('keydown',e=>{
const h=window.innerHeight;if(['ArrowDown','ArrowRight','PageDown',' '].includes(e.key)){d.scrollBy({top:h,behavior:'smooth'});e.preventDefault()}
if(['ArrowUp','ArrowLeft','PageUp'].includes(e.key)){d.scrollBy({top:-h,behavior:'smooth'});e.preventDefault()}});
</script></body></html>
""".trimIndent()
    }
}
