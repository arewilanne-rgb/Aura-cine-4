package com.example.browser

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class LocalMediaEntry(
    val id: String,
    val uri: Uri,
    val title: String,
    val mimeType: String,
)

/**
 * Serves user-selected local videos (via Android SAF Document Picker, zero storage permissions)
 * on the virtual offline origin `https://aura.local/` so WebView plays them 100% offline with
 * full HTTP 206 byte-range seeking, CORS headers, and the full Aura Next 3D+ DSP AudioWorklet.
 */
class AuraLocalMediaServer(private val context: Context) {

    private val registry = ConcurrentHashMap<String, LocalMediaEntry>()
    private val sessionToken: String = generateSessionToken()
    private val sessionTokenBytes: ByteArray = sessionToken.toByteArray(Charsets.UTF_8)

    fun register(entry: LocalMediaEntry) {
        registry[entry.id] = entry
    }

    fun remove(id: String) {
        registry.remove(id)
    }

    fun retainOnly(validIds: Set<String>) {
        registry.keys.retainAll(validIds)
    }

    fun playerUrl(id: String): String = "$LOCAL_ORIGIN/player?id=${Uri.encode(id)}&token=$sessionToken"

    private fun isTokenValid(uri: Uri): Boolean {
        val provided = uri.getQueryParameter("token") ?: return false
        return MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), sessionTokenBytes)
    }

    fun handleRequest(request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        if (!uri.host.equals(LOCAL_HOST, ignoreCase = true)) return null

        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                204,
                "No Content",
                corsHeaders(),
                ByteArrayInputStream(ByteArray(0))
            )
        }

        val path = uri.path.orEmpty()
        return when {
            path == "/player" || path == "/" || path.isBlank() -> {
                if (!isTokenValid(uri)) {
                    return textResponse(403, "Forbidden", "Accès local non autorisé.")
                }
                val id = uri.getQueryParameter("id").orEmpty()
                servePlayerHtml(id)
            }
            path.startsWith("/media/") -> {
                if (!isTokenValid(uri)) {
                    return textResponse(403, "Forbidden", "Accès au flux local non autorisé.")
                }
                val id = path.removePrefix("/media/").substringBefore('/')
                serveLocalMediaStream(id, request)
            }
            path == "/favicon.ico" -> {
                WebResourceResponse(
                    "image/x-icon",
                    null,
                    204,
                    "No Content",
                    mapOf("Cache-Control" to "max-age=86400"),
                    ByteArrayInputStream(ByteArray(0))
                )
            }
            else -> textResponse(404, "Not Found", "Ressource locale introuvable.")
        }
    }

    private fun servePlayerHtml(id: String): WebResourceResponse {
        val entry = registry[id]
        val html = if (entry == null) {
            buildMissingVideoHtml()
        } else {
            buildCinemaPlayerHtml(entry)
        }
        val bytes = html.toByteArray(Charsets.UTF_8)
        val headers = LinkedHashMap<String, String>().apply {
            put("Content-Type", "text/html; charset=utf-8")
            put("Cache-Control", "no-store")
            put("Content-Length", bytes.size.toString())
        }
        return WebResourceResponse(
            "text/html",
            "utf-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(bytes)
        )
    }

    private fun serveLocalMediaStream(id: String, request: WebResourceRequest): WebResourceResponse {
        val entry = registry[id] ?: return textResponse(404, "Not Found", "Vidéo introuvable.")

        val afd = runCatching {
            context.contentResolver.openAssetFileDescriptor(entry.uri, "r")
        }.getOrNull() ?: return textResponse(403, "Forbidden", "Accès au fichier local refusé ou déplacé.")

        return try {
            val fis = afd.createInputStream()
            val totalLength = resolveTotalLength(afd, fis)
            val mimeType = entry.mimeType.ifBlank { guessMimeType(entry.title) }

            val rangeHeader = request.requestHeaders?.entries
                ?.firstOrNull { it.key.equals("Range", ignoreCase = true) }
                ?.value
                ?.trim()

            val isHead = request.method.equals("HEAD", ignoreCase = true)

            if (totalLength > 0L && !rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true)) {
                val range = parseByteRange(rangeHeader, totalLength)
                if (range == null) {
                    runCatching { fis.close() }
                    runCatching { afd.close() }
                    val headers = corsHeaders().apply {
                        put("Content-Range", "bytes */$totalLength")
                    }
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        416,
                        "Range Not Satisfiable",
                        headers,
                        ByteArrayInputStream(ByteArray(0))
                    )
                }

                val (start, end) = range
                val contentLength = end - start + 1L
                val headers = corsHeaders().apply {
                    put("Accept-Ranges", "bytes")
                    put("Content-Type", mimeType)
                    put("Content-Range", "bytes $start-$end/$totalLength")
                    put("Content-Length", contentLength.toString())
                    put("Cache-Control", "no-store")
                }
                if (isHead) {
                    runCatching { fis.close() }
                    runCatching { afd.close() }
                    return WebResourceResponse(
                        mimeType,
                        null,
                        206,
                        "Partial Content",
                        headers,
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                seekInputStream(fis, start)
                val boundedStream = BoundedAfdInputStream(fis, afd, contentLength)
                WebResourceResponse(
                    mimeType,
                    null,
                    206,
                    "Partial Content",
                    headers,
                    boundedStream
                )
            } else {
                val headers = corsHeaders().apply {
                    put("Accept-Ranges", "bytes")
                    put("Content-Type", mimeType)
                    if (totalLength > 0L) {
                        put("Content-Length", totalLength.toString())
                    }
                    put("Cache-Control", "no-store")
                }
                if (isHead) {
                    runCatching { fis.close() }
                    runCatching { afd.close() }
                    return WebResourceResponse(
                        mimeType,
                        null,
                        200,
                        "OK",
                        headers,
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                val wrappedStream = BoundedAfdInputStream(
                    fis,
                    afd,
                    if (totalLength > 0L) totalLength else Long.MAX_VALUE
                )
                WebResourceResponse(
                    mimeType,
                    null,
                    200,
                    "OK",
                    headers,
                    wrappedStream
                )
            }
        } catch (_: Exception) {
            runCatching { afd.close() }
            textResponse(500, "Internal Server Error", "Erreur lors de la lecture du fichier local.")
        }
    }

    private fun resolveTotalLength(afd: AssetFileDescriptor, fis: FileInputStream): Long {
        if (afd.length >= 0L) return afd.length
        val statSize = runCatching { afd.parcelFileDescriptor.statSize }.getOrDefault(-1L)
        if (statSize > 0L) return statSize
        return runCatching { fis.channel.size() }.getOrDefault(-1L)
    }

    private fun seekInputStream(fis: FileInputStream, offset: Long) {
        if (offset <= 0L) return
        val sought = runCatching {
            fis.channel.position(offset)
            true
        }.getOrDefault(false)
        if (!sought) {
            var remaining = offset
            while (remaining > 0L) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0L) break
                remaining -= skipped
            }
        }
    }

    private fun parseByteRange(rangeHeader: String, totalLength: Long): Pair<Long, Long>? {
        val spec = rangeHeader.substringAfter("=", "").substringBefore(",").trim()
        if (!spec.contains('-')) return null
        val startStr = spec.substringBefore('-').trim()
        val endStr = spec.substringAfter('-').trim()

        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (totalLength - suffix).coerceAtLeast(0L)
            end = totalLength - 1L
        } else {
            start = startStr.toLongOrNull() ?: return null
            end = if (endStr.isEmpty()) {
                totalLength - 1L
            } else {
                (endStr.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
            }
        }

        if (start < 0L || start >= totalLength || end < start) return null
        return start to end
    }

    private fun corsHeaders(): LinkedHashMap<String, String> = LinkedHashMap<String, String>().apply {
        put("Access-Control-Allow-Origin", LOCAL_ORIGIN)
        put("Vary", "Origin")
        put("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
        put("Access-Control-Allow-Headers", "Range, Content-Type, Accept")
        put("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
    }

    private fun textResponse(status: Int, reason: String, message: String): WebResourceResponse {
        val bytes = message.toByteArray(Charsets.UTF_8)
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            status,
            reason,
            corsHeaders().apply { put("Content-Length", bytes.size.toString()) },
            ByteArrayInputStream(bytes)
        )
    }

    private fun buildCinemaPlayerHtml(entry: LocalMediaEntry): String {
        val safeTitle = escapeHtml(entry.title)
        val mediaSrc = "$LOCAL_ORIGIN/media/${Uri.encode(entry.id)}?token=$sessionToken"
        return """
<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>$safeTitle — Aura Ciné</title>
<style>
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  html, body {
    margin: 0; padding: 0; width: 100%; height: 100%;
    background: #06080c; color: #f1f5f9;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    overflow: hidden;
  }
  .shell {
    display: flex; flex-direction: column; width: 100%; height: 100%;
    background: radial-gradient(circle at 50% 0%, #111827 0%, #06080c 62%);
  }
  .topbar {
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    padding: 12px 16px;
    background: rgba(12, 16, 24, 0.92);
    border-bottom: 1px solid rgba(255, 255, 255, 0.08);
    flex-shrink: 0;
  }
  .title-wrap { min-width: 0; flex: 1; }
  .badge {
    display: inline-flex; align-items: center; gap: 6px;
    font-size: 10px; font-weight: 700; letter-spacing: 0.7px;
    text-transform: uppercase; color: #7dd3fc;
    margin-bottom: 3px;
  }
  .dot {
    width: 7px; height: 7px; border-radius: 50%;
    background: #38bdf8; box-shadow: 0 0 8px rgba(56, 189, 248, 0.7);
  }
  .title {
    font-size: 14px; font-weight: 600; color: #f8fafc;
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .stage {
    position: relative; flex: 1; min-height: 0;
    display: flex; align-items: center; justify-content: center;
    background: #000;
  }
  video {
    width: 100%; height: 100%; max-height: 100%;
    background: #000; object-fit: contain; outline: none;
  }
  video.fill-mode { object-fit: cover; }
  .controls {
    display: flex; align-items: center; justify-content: center;
    flex-wrap: wrap; gap: 8px; padding: 10px 14px;
    background: rgba(12, 16, 24, 0.94);
    border-top: 1px solid rgba(255, 255, 255, 0.08);
    flex-shrink: 0;
  }
  .btn {
    min-height: 40px; padding: 0 14px; border-radius: 12px;
    border: 1px solid rgba(255, 255, 255, 0.14);
    background: rgba(255, 255, 255, 0.06); color: #e2e8f0;
    font-size: 12px; font-weight: 600; cursor: pointer;
    display: inline-flex; align-items: center; justify-content: center; gap: 6px;
  }
  .btn:active { background: rgba(56, 189, 248, 0.25); border-color: rgba(56, 189, 248, 0.6); }
  .btn-accent {
    background: rgba(245, 158, 11, 0.16);
    border-color: rgba(245, 158, 11, 0.45);
    color: #fcd34d;
  }
  .error-banner {
    display: none; position: absolute; inset: 16px; margin: auto;
    max-width: 420px; height: fit-content; padding: 18px;
    border-radius: 16px; background: rgba(20, 24, 34, 0.96);
    border: 1px solid rgba(248, 113, 113, 0.45);
    text-align: center; color: #fecaca; font-size: 13px; line-height: 1.5;
  }
</style>
</head>
<body>
<div class="shell">
  <div class="topbar">
    <div class="title-wrap">
      <div class="badge"><span class="dot"></span>Hors ligne · Aura Next 3D+</div>
      <div class="title">$safeTitle</div>
    </div>
  </div>
  <div class="stage">
    <video id="auraLocalVideo" controls autoplay playsinline crossorigin="anonymous" preload="metadata" src="$mediaSrc"></video>
    <div id="errBox" class="error-banner">
      Impossible de lire cette vidéo locale. Le fichier a peut-être été déplacé ou son codec n’est pas pris en charge par le décodeur matériel.
    </div>
  </div>
  <div class="controls">
    <button class="btn" id="btnBack10" type="button">-10 s</button>
    <button class="btn" id="btnFwd10" type="button">+10 s</button>
    <button class="btn" id="btnSpeed" type="button">Vitesse 1×</button>
    <button class="btn" id="btnFit" type="button">Ratio : Adapter</button>
    <button class="btn btn-accent" id="btnFs" type="button">Plein écran</button>
  </div>
</div>
<script>
(function(){
  var v = document.getElementById("auraLocalVideo");
  var errBox = document.getElementById("errBox");
  var speeds = [0.75, 1, 1.25, 1.5, 2];
  var speedIdx = 1;
  var fillMode = false;

  document.getElementById("btnBack10").addEventListener("click", function(){
    if (v && isFinite(v.currentTime)) v.currentTime = Math.max(0, v.currentTime - 10);
  });
  document.getElementById("btnFwd10").addEventListener("click", function(){
    if (v && isFinite(v.currentTime)) {
      var target = v.currentTime + 10;
      v.currentTime = isFinite(v.duration) ? Math.min(v.duration, target) : target;
    }
  });
  var btnSpeed = document.getElementById("btnSpeed");
  btnSpeed.addEventListener("click", function(){
    speedIdx = (speedIdx + 1) % speeds.length;
    v.playbackRate = speeds[speedIdx];
    btnSpeed.textContent = "Vitesse " + speeds[speedIdx] + "×";
  });
  var btnFit = document.getElementById("btnFit");
  btnFit.addEventListener("click", function(){
    fillMode = !fillMode;
    v.classList.toggle("fill-mode", fillMode);
    btnFit.textContent = fillMode ? "Ratio : Remplir" : "Ratio : Adapter";
  });
  document.getElementById("btnFs").addEventListener("click", function(){
    if (v.requestFullscreen) v.requestFullscreen().catch(function(){});
    else if (v.webkitEnterFullscreen) v.webkitEnterFullscreen();
  });
  v.addEventListener("error", function(){
    if (errBox) errBox.style.display = "block";
  });
  v.addEventListener("loadeddata", function(){
    if (errBox) errBox.style.display = "none";
  });
})();
</script>
</body>
</html>
        """.trimIndent()
    }

    private fun buildMissingVideoHtml(): String = """
<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Aura Ciné — Hors ligne</title>
<style>
  html, body {
    margin: 0; height: 100%; background: #06080c; color: #e2e8f0;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    display: flex; align-items: center; justify-content: center; text-align: center; padding: 24px;
  }
  .card {
    max-width: 360px; padding: 24px; border-radius: 18px;
    background: #0f141e; border: 1px solid rgba(255,255,255,0.1);
  }
  h1 { font-size: 17px; margin: 0 0 8px; }
  p { font-size: 13px; color: #94a3b8; margin: 0; line-height: 1.5; }
</style>
</head>
<body>
  <div class="card">
    <h1>Aucune vidéo locale sélectionnée</h1>
    <p>Ouvrez l’onglet Hors ligne ou touchez le bouton vidéo locale pour lancer un film avec Aura Next 3D+.</p>
  </div>
</body>
</html>
    """.trimIndent()

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private class BoundedAfdInputStream(
        private val delegate: FileInputStream,
        private val afd: AssetFileDescriptor,
        private var remaining: Long,
    ) : InputStream() {
        private val closed = AtomicBoolean(false)

        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b != -1) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val maxRead = minOf(len.toLong(), remaining).toInt()
            val count = delegate.read(b, off, maxRead)
            if (count > 0) remaining -= count
            return count
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { delegate.close() }
                runCatching { afd.close() }
            }
        }
    }

    companion object {
        const val LOCAL_HOST = "aura.local"
        const val LOCAL_ORIGIN = "https://aura.local"

        fun guessMimeType(filename: String): String {
            val lower = filename.lowercase()
            return when {
                lower.endsWith(".webm") -> "video/webm"
                lower.endsWith(".mkv") -> "video/x-matroska"
                lower.endsWith(".mov") -> "video/quicktime"
                lower.endsWith(".m4v") -> "video/x-m4v"
                lower.endsWith(".3gp") -> "video/3gpp"
                lower.endsWith(".ts") -> "video/mp2t"
                lower.endsWith(".ogv") || lower.endsWith(".ogg") -> "video/ogg"
                lower.endsWith(".avi") -> "video/x-msvideo"
                else -> "video/mp4"
            }
        }

        private fun generateSessionToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            val sb = StringBuilder(32)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            return sb.toString()
        }
    }
}
