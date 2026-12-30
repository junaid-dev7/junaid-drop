package org.openawdl.app

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.io.ByteArrayInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Local Wi-Fi file transfer: a tiny HTTP server (raw ServerSocket, no deps).
 * iPhone Safari opens http://<phone-ip>:8765/?t=<token> on the same
 * Wi-Fi/hotspot, uploads files (saved via [onUploaded]) and downloads the
 * files the Android user shared. Runs only while started from the UI.
 */
class WifiTransferServer(
    private val tempDir: File,
    private val sharedFiles: () -> List<File>,
    private val onUploaded: (temp: File, name: String) -> String,
    private val onEvent: (String) -> Unit,
) {
    val token: String = buildString {
        val r = SecureRandom()
        repeat(6) { append("abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)]) }
    }

    @Volatile private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "junaiddrop-http").apply { isDaemon = true } }

    val running: Boolean get() = server != null
    val port: Int get() = server?.localPort ?: PORT

    fun start(): Boolean {
        if (running) return true
        return try {
            val s = ServerSocket(PORT)
            server = s
            tempDir.mkdirs()
            pool.execute {
                while (!s.isClosed) {
                    try {
                        val client = s.accept()
                        pool.execute { handle(client) }
                    } catch (e: Exception) {
                        if (!s.isClosed) onEvent("Server error: ${e.message}")
                    }
                }
            }
            onEvent("Wi-Fi transfer started")
            true
        } catch (e: Exception) {
            onEvent("Could not start server: ${e.message}")
            false
        }
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        onEvent("Wi-Fi transfer stopped")
    }

    fun urls(): List<String> = localIps().map { "http://$it:$port/?t=$token" }

    private fun handle(client: Socket) {
        client.use { sock ->
            // v0.4 speed: no Nagle delay + HTTP keep-alive so iPhone Safari
            // reuses one connection for page, upload and downloads instead of
            // a fresh TCP handshake (slow on hotspot) for every request.
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream(), 256 * 1024)
            val out = BufferedOutputStream(sock.getOutputStream(), 256 * 1024)
            while (true) {
                val requestLine = try { readLine(input) } catch (_: Exception) { null } ?: return
                if (requestLine.isEmpty()) continue
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val target = parts[1]
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val i = line.indexOf(':')
                    if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                }
                val keepAlive = headers["connection"]?.lowercase() != "close"
                val path = target.substringBefore('?')
                val query = parseQuery(target.substringAfter('?', ""))
                if (path == "/favicon.ico") {
                    respond(out, 404, "text/plain", ByteArray(0), keepAlive)
                } else if (query["t"] != token) {
                    respond(out, 403, "text/plain", "Wrong or missing token. Open the exact link shown in Junaid Drop.".toByteArray(), keepAlive)
                } else when {
                    method == "GET" && (path == "/" || path == "/index.html") ->
                        respond(out, 200, "text/html; charset=utf-8", page().toByteArray(Charsets.UTF_8), keepAlive)
                    method == "POST" && path == "/upload" -> {
                        if (headers["expect"]?.lowercase()?.contains("100-continue") == true) {
                            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); out.flush()
                        }
                        sock.soTimeout = 120_000
                        handleUpload(input, out, headers, keepAlive)
                        sock.soTimeout = 30_000
                    }
                    method == "GET" && path.startsWith("/download/") -> {
                        val idx = path.removePrefix("/download/").toIntOrNull()
                        val file = idx?.let { sharedFiles().getOrNull(it) }
                        if (file == null || !file.exists()) {
                            respond(out, 404, "text/plain", "File not found".toByteArray(), keepAlive)
                        } else {
                            onEvent("Sending ${file.name} (${human(file.length())}) to iPhone…")
                            val head = "HTTP/1.1 200 OK\r\nContent-Type: ${mimeOf(file.name)}\r\n" +
                                "Content-Length: ${file.length()}\r\n" +
                                "Content-Disposition: attachment; filename=\"${file.name.replace("\"", "")}\"\r\n" +
                                "Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n"
                            out.write(head.toByteArray()); out.flush()
                            file.inputStream().use { it.copyTo(out, 256 * 1024) }
                            out.flush()
                            onEvent("Sent ${file.name} ✓")
                        }
                    }
                    else -> respond(out, 404, "text/plain", "Not found".toByteArray(), keepAlive)
                }
                if (!keepAlive) return
            }
        }
    }

    private fun handleUpload(input: InputStream, out: OutputStream, headers: Map<String, String>, keepAlive: Boolean = false) {
        val ctype = headers["content-type"] ?: ""
        val boundary = ctype.substringAfter("boundary=", "").trim().trim('"')
        val length = headers["content-length"]?.toLongOrNull() ?: -1
        if (boundary.isEmpty() || length <= 0) {
            respond(out, 400, "text/plain", "Bad upload".toByteArray(), keepAlive); return
        }
        val started = System.currentTimeMillis()
        val counting = CountingInputStream(input, length) { pct ->
            val secs = maxOf(1L, (System.currentTimeMillis() - started) / 1000)
            val done = length * pct / 100
            onEvent("Receiving… $pct% • ${human(done / secs)}/s")
        }
        val saved = mutableListOf<String>()
        try {
            parseMultipart(counting, boundary) { name, stream ->
                val safe = name.substringAfterLast('/').substringAfterLast('\\')
                    .ifBlank { "file-${System.currentTimeMillis()}" }
                val temp = File(tempDir, "up-${System.nanoTime()}.tmp")
                FileOutputStream(temp).use { stream.copyTo(it, 256 * 1024) }
                val where = onUploaded(temp, safe)
                saved.add(safe)
                onEvent("Received $safe → $where ✓")
            }
            respond(out, 200, "text/plain; charset=utf-8",
                ("OK: " + saved.joinToString(", ")).toByteArray(Charsets.UTF_8), keepAlive)
        } catch (e: Exception) {
            onEvent("Upload failed: ${e.message}")
            try { respond(out, 500, "text/plain", "Upload failed: ${e.message}".toByteArray(), keepAlive) } catch (_: Exception) {}
        }
    }

    /** Streaming multipart parser: calls [onPart] for each file part. */
    private fun parseMultipart(input: InputStream, boundary: String, onPart: (String, InputStream) -> Unit) {
        val endMarker = "\r\n--$boundary".toByteArray()
        var stream: InputStream = input
        var line = readLine(stream) ?: return
        while (!line.startsWith("--$boundary")) {
            line = readLine(stream) ?: return
        }
        while (true) {
            if (line == "--$boundary--") return
            var disposition = ""
            while (true) {
                val h = readLine(stream) ?: return
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-disposition:")) disposition = h
            }
            val filename = Regex("""filename="([^"]*)"""").find(disposition)?.groupValues?.get(1) ?: ""
            val partStream = BoundaryInputStream(stream, endMarker)
            if (filename.isNotEmpty()) onPart(filename, partStream) else partStream.copyTo(DevNull)
            stream = SequenceInputStream(ByteArrayInputStream(partStream.leftover), input)
            val tail = ByteArray(2)
            var read = 0
            while (read < 2) {
                val n = stream.read(tail, read, 2 - read)
                if (n < 0) return
                read += n
            }
            if (tail[0] == '-'.code.toByte() && tail[1] == '-'.code.toByte()) return
            line = "--$boundary"
        }
    }

    private fun page(): String {
        val files = sharedFiles()
        val downloads = if (files.isEmpty()) "<p class=muted>No files shared from Android yet.</p>"
        else files.mapIndexed { i, f ->
            val mime = mimeOf(f.name)
            val media = mime.startsWith("image/") || mime.startsWith("video/")
            val saveBtn = if (media)
                " <button class=save onclick=\"savePhotos($i,'${esc(f.name)}','$mime')\">Save to Photos</button>" +
                "<div class=muted style=\"font-size:13px\">Tap Save to Photos, then choose Save Image/Video. Or long-press the preview.</div>" +
                (if (mime.startsWith("image/")) "<img src=\"/download/$i?t=$token\" style=\"max-width:100%;border-radius:12px;margin-top:8px\">"
                 else "<video src=\"/download/$i?t=$token\" controls playsinline preload=\"metadata\" style=\"max-width:100%;border-radius:12px;margin-top:8px\"></video>")
            else ""
            "<li><a href=\"/download/$i?t=$token\">⬇ ${esc(f.name)}</a> <span class=muted>${human(f.length())}</span>$saveBtn</li>"
        }.joinToString("\n")
        // v0.4: accept="image/*,video/*" makes iOS open the fast Photo
        // picker directly. Without accept, iOS shows a slow all-files
        // browser that scans Files + library (the reported lag).
        // Separate Files button with document types for non-media.
        // Auto-upload on select: one tap less, no waiting.
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="icon" href="data:,">
<title>Junaid Drop</title>
<style>body{font-family:-apple-system,sans-serif;background:#0a192f;color:#e6f1ff;margin:0;padding:20px}
.card{background:#112240;border-radius:16px;padding:20px;margin-bottom:16px}
h1{font-size:26px;margin:0 0 4px}.muted{color:#8892b0}
.btn{display:block;background:#0284c7;color:#fff;border-radius:14px;padding:18px;font-size:18px;text-align:center;margin:12px 0}
.btn2{background:#1e3a5f}input[type=file]{display:none}
a{color:#38bdf8;text-decoration:none;font-size:17px}li{margin:12px 0;list-style:none}ul{padding:0}
progress{width:100%;height:14px;display:none}.save{background:#16a34a;color:#fff;border:0;border-radius:10px;padding:10px 14px;font-size:15px;margin-left:8px}</style></head><body>
<div class="card"><h1>💧 Junaid Drop</h1><p class="muted">Send files to this Android phone</p>
<label class="btn" for="pm">📷 Choose Photos / Videos (Original)</label>
<input type="file" id="pm" accept="image/*,video/*,image/heic,image/heif,video/quicktime,.heic,.heif,.mov,.mp4,.m4v" multiple>
<label class="btn btn2" for="pf">📁 Choose Files — Original HEIC / MOV</label>
<input type="file" id="pf" accept=".pdf,.zip,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.txt,.mp3,.apk,.heic,.heif,.mov,.mp4,.m4v,.jpg,.jpeg,.png" multiple>
<p class="muted" style="font-size:14px;line-height:1.5">⚡ <b>Slow preparing?</b> iPhone converts HEIC/HEVC photos &amp; videos before sending. To send originals fast: in the photo picker tap the <b>options (…)</b> button → <b>Format → Current</b> → Done. iPhone remembers it. Files saved in the Files app also send as originals via Choose Files.</p>
<progress id="p" max="100" value="0"></progress><p id="s"></p></div>
<div class="card"><h2>Download from Android</h2><ul>$downloads</ul></div>
<script>
// v0.4: upload queue — 4 parallel, one file per request, keep-alive.
// No per-file DOM/preview, so selecting 1000-2000 items does not freeze
// the page; only count + total size + overall progress are shown.
function up(fileList){
var files=Array.prototype.slice.call(fileList);if(!files.length)return;
var total=0;for(var i=0;i<files.length;i++)total+=files[i].size;
var p=document.getElementById('p'),s=document.getElementById('s');
p.style.display='block';p.value=0;
var doneBytes=0,doneCount=0,failed=0,idx=0,active=0;
var inFlight={};
function fmt(b){return b>1073741824?(b/1073741824).toFixed(2)+' GB':b>1048576?(b/1048576).toFixed(1)+' MB':Math.round(b/1024)+' KB'}
function show(){
var cur=0;for(var k in inFlight)cur+=inFlight[k];
var pct=total?Math.round((doneBytes+cur)*100/total):100;
p.value=pct;
s.textContent='Sending '+doneCount+' / '+files.length+' files • '+fmt(doneBytes+cur)+' / '+fmt(total)+' • '+pct+'%'+(failed?' • '+failed+' failed':'');
}
show();
function next(){
while(active<4&&idx<files.length){
(function(file){
active++;var id=idx;inFlight[id]=0;
var fd=new FormData();fd.append('file',file);
var x=new XMLHttpRequest();
x.upload.onprogress=function(e){if(e.lengthComputable){inFlight[id]=e.loaded;show()}};
x.onload=function(){delete inFlight[id];active--;
if(x.status==200){doneBytes+=file.size;doneCount++}else failed++;
show();next();finish()};
x.onerror=function(){delete inFlight[id];active--;failed++;show();next();finish()};
x.open('POST','/upload?t=$token');x.send(fd);
})(files[idx++]);
}
}
function finish(){
if(doneCount+failed>=files.length){
p.value=100;
s.textContent='Done ✓ '+doneCount+' / '+files.length+' files • '+fmt(total)+(failed?' • '+failed+' failed, select those again':'');
setTimeout(function(){p.style.display='none'},1500);
}
}
next();
}
function prep(){document.getElementById('s').textContent='Preparing on iPhone… if this takes long, set Format → Current in the picker options (see tip above).'}
document.getElementById('pm').onclick=prep;
document.getElementById('pf').onclick=prep;
document.getElementById('pm').onchange=function(){up(this.files);this.value=''};
document.getElementById('pf').onchange=function(){up(this.files);this.value=''};
async function savePhotos(i,name,mime){
var s=document.getElementById('s');s.textContent='Preparing '+name+'…';
try{var r=await fetch('/download/'+i+'?t=$token');var b=await r.blob();
var file=new File([b],name,{type:mime});
if(navigator.canShare&&navigator.canShare({files:[file]})){
await navigator.share({files:[file]});s.textContent='Choose Save Image/Video ✓';
}else{s.textContent='Long-press the preview below and tap Save to Photos.'}
}catch(e){if(e.name!='AbortError')s.textContent='Long-press the preview and tap Save to Photos.'}}
</script></body></html>"""
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, keepAlive: Boolean = false) {
        val reason = mapOf(200 to "OK", 400 to "Bad Request", 403 to "Forbidden", 404 to "Not Found", 500 to "Error")[code] ?: "OK"
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n").toByteArray())
        out.write(body); out.flush()
    }

    companion object {
        const val PORT = 8765
        fun localIps(): List<String> {
            val ips = mutableListOf<Pair<Int, String>>()
            try {
                for (iface in NetworkInterface.getNetworkInterfaces()) {
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.lowercase()
                    val priority = when {
                        name.startsWith("wlan") -> 0
                        name.startsWith("ap") || name.contains("softap") -> 1
                        name.startsWith("swlan") -> 1
                        else -> 2
                    }
                    for (addr in iface.inetAddresses) {
                        if (addr is Inet4Address && addr.isSiteLocalAddress) {
                            ips.add(priority to addr.hostAddress)
                        }
                    }
                }
            } catch (_: Exception) {}
            return ips.sortedBy { it.first }.map { it.second }.distinct()
        }
        fun human(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
            else -> String.format("%.2f GB", bytes / 1073741824.0)
        }
        fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"
            "webp" -> "image/webp"; "heic" -> "image/heic"; "heif" -> "image/heif"; "mp4" -> "video/mp4"
            "mov" -> "video/quicktime"; "m4v" -> "video/x-m4v"; "mkv" -> "video/x-matroska"; "mp3" -> "audio/mpeg"
            "pdf" -> "application/pdf"; "zip" -> "application/zip"; "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}

private object DevNull : OutputStream() {
    override fun write(b: Int) {}
    override fun write(b: ByteArray, off: Int, len: Int) {}
}

private class CountingInputStream(
    private val inner: InputStream,
    private val total: Long,
    private val onPct: (Int) -> Unit,
) : InputStream() {
    private var read = 0L
    private var lastPct = -1
    override fun read(): Int {
        val b = inner.read(); if (b >= 0) tick(1); return b
    }
    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        val n = inner.read(buf, off, len); if (n > 0) tick(n.toLong()); return n
    }
    private fun tick(n: Long) {
        read += n
        if (total > 0) {
            val pct = (read * 100 / total).toInt()
            if (pct != lastPct && pct % 5 == 0) { lastPct = pct; onPct(pct) }
        }
    }
}

/** Stream that ends at [marker] (marker consumed, not emitted). */
private class BoundaryInputStream(
    private val inner: InputStream,
    private val marker: ByteArray,
) : InputStream() {
    private var queue = ByteArray(0)
    private var qpos = 0
    private var carry = ByteArray(0) // possible partial marker at chunk end
    private var done = false
    private var eof = false

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(out: ByteArray, off: Int, len: Int): Int {
        while (qpos >= queue.size) {
            if (done || eof) return -1
            fill()
        }
        val n = minOf(len, queue.size - qpos)
        System.arraycopy(queue, qpos, out, off, n)
        qpos += n
        return n
    }

    private fun fill() {
        val chunk = ByteArray(256 * 1024)
        val n = inner.read(chunk)
        if (n < 0) {
            eof = true
            queue = carry; qpos = 0; carry = ByteArray(0)
            return
        }
        val data = carry + chunk.copyOf(n)
        val idx = indexOf(data, marker)
        if (idx >= 0) {
            // Bytes after marker belong to multipart framing; push them back
            // by exposing via a tiny replay stream is complex, so the caller
            // reads framing from `inner` — therefore marker must be at a
            // position where following bytes are read separately. We handle
            // this by keeping leftover in a static replay buffer.
            queue = data.copyOf(idx); qpos = 0
            leftover = data.copyOfRange(idx + marker.size, data.size)
            done = true
            return
        }
        val keep = minOf(marker.size - 1, data.size)
        queue = data.copyOf(data.size - keep); qpos = 0
        carry = data.copyOfRange(data.size - keep, data.size)
    }

    // Per-instance leftover: a shared static raced between parallel
    // uploads and caused read timeouts with many files.
    var leftover: ByteArray = ByteArray(0)
}

// Boyer-Moore-Horspool: far faster than naive scan on large uploads.
private fun indexOf(data: ByteArray, marker: ByteArray): Int {
    if (marker.isEmpty() || data.size < marker.size) return -1
    val skip = IntArray(256) { marker.size }
    for (i in 0 until marker.size - 1) skip[marker[i].toInt() and 0xFF] = marker.size - 1 - i
    var i = 0
    val last = data.size - marker.size
    while (i <= last) {
        var j = marker.size - 1
        while (j >= 0 && data[i + j] == marker[j]) j--
        if (j < 0) return i
        i += skip[data[i + marker.size - 1].toInt() and 0xFF]
    }
    return -1
}

private fun readLine(input: InputStream): String? {
    val sb = ByteArrayOutputStream()
    var prev = -1
    while (true) {
        val b = input.read()
        if (b < 0) return if (sb.size() == 0) null else sb.toString(Charsets.UTF_8.name())
        if (b == '\n'.code) break
        if (prev == '\r'.code) sb.write(prev)
        if (b != '\r'.code) sb.write(b)
        prev = b
        if (sb.size() > 8192) break
    }
    return sb.toString(Charsets.UTF_8.name())
}

private fun parseQuery(q: String): Map<String, String> =
    q.split('&').filter { it.contains('=') }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to
            URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }
