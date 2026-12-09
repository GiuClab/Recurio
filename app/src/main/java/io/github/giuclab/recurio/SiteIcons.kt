// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.giuclab.recurio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.net.*
import java.io.File
import java.security.MessageDigest

/** Optional network operation: only public HTTPS pages, no browser cookies, bounded downloads. */
object SiteIcons {
 private fun publicHost(host: String): Boolean = runCatching {
  !host.endsWith(".local") && host != "localhost" && InetAddress.getAllByName(host).all {
   !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress && !it.isMulticastAddress &&
    !(it is Inet6Address && (it.address[0].toInt() and 0xfe) == 0xfc)
  }
 }.getOrDefault(false)
 private data class Response(val url: URL, val bytes: ByteArray)

 private fun download(url: URL, host: String, max: Int, deadline: Long, redirects: Int = 0): Response? = try {
  request(url, host, max, deadline, redirects)
 } catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }

 private fun request(url: URL, host: String, max: Int, deadline: Long, redirects: Int): Response? {
  if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
  if (url.protocol != "https" || url.host.lowercase(Locale.ROOT) !in listOf(host, "www.$host") || url.userInfo != null || url.port !in listOf(-1, 443) || !publicHost(url.host) || redirects > 3) return null
  val c = url.openConnection() as HttpURLConnection
  try {
   val timeout = (deadline - android.os.SystemClock.elapsedRealtime()).coerceIn(1, 3500).toInt()
   c.connectTimeout = timeout; c.readTimeout = timeout; c.instanceFollowRedirects = false
   c.useCaches = false
   c.setRequestProperty("User-Agent", "Recurio/0.1 (website icon)")
   val status = c.responseCode
   if (status in 300..399) return c.getHeaderField("Location")?.let { download(URL(url, it), host, max, deadline, redirects + 1) }
   if (status != 200 || c.contentLength > max) return null
   return c.inputStream.use { input ->
    val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
    while (output.size() <= max) {
     if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
     val count = input.read(buffer, 0, minOf(buffer.size, max + 1 - output.size()))
     if (count < 0) break
     output.write(buffer, 0, count)
    }
    output.toByteArray().takeIf { it.size <= max }?.let { Response(url, it) }
   }
  } finally { c.disconnect() }
 }
 private fun cacheFile(dir: File, host: String): File {
  val key = MessageDigest.getInstance("SHA-256").digest(host.toByteArray()).joinToString("") { "%02x".format(it) }
  return File(File(dir, "icons"), "$key.png")
 }

 /** Disk only; safe to use from a reminder without contacting a website. */
 fun cached(ctx: Context, host: String): Bitmap? =
  runCatching { AtomicFile(cacheFile(ctx.filesDir, host)).openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()
   ?: BitmapFactory.decodeFile(cacheFile(ctx.cacheDir, host).path)

 private val linkTags = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)

 private fun iconLinks(response: Response): List<URL> {
  fun attr(tag: String, name: String): String? =
   Regex("""(?:^|\\s)$name\\s*=\\s*(?:"([^"]*)"|'([^']*)'|([^\\s>]+))""", RegexOption.IGNORE_CASE)
    .find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.replace("&amp;", "&")
  return linkTags.findAll(response.bytes.toString(Charsets.UTF_8)).mapNotNull { match ->
   val tag = match.value
   val rel = attr(tag, "rel")?.lowercase(Locale.ROOT)?.split(Regex("\\s+")).orEmpty()
   if (rel.none { it in setOf("icon", "apple-touch-icon", "apple-touch-icon-precomposed") }) return@mapNotNull null
   val href = attr(tag, "href") ?: return@mapNotNull null
   runCatching { URL(response.url, href) }.getOrNull()
  }.filter { it.protocol == "https" && it.host.lowercase(Locale.ROOT).removePrefix("www.") ==
   response.url.host.lowercase(Locale.ROOT).removePrefix("www.") }
   .distinctBy { it.toExternalForm() }.take(8).toList()
 }

 private fun decodeRaster(bytes: ByteArray): Bitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
  if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048) return null
  val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 128).coerceAtLeast(1) }
  return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { bitmap ->
   val side = maxOf(bitmap.width, bitmap.height)
   if (side <= 128) bitmap else Bitmap.createScaledBitmap(bitmap,
    (bitmap.width * 128 / side).coerceAtLeast(1), (bitmap.height * 128 / side).coerceAtLeast(1), true)
  }
 }

 private fun decodeIcon(bytes: ByteArray): Bitmap? {
  decodeRaster(bytes)?.let { return it }
  // Android does not reliably decode ICO containers. Try bounded embedded PNG frames.
  if (bytes.size < 22) return null
  val ico = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
  if (ico.getShort(0).toInt() != 0 || ico.getShort(2).toInt() != 1) return null
  val count = ico.getShort(4).toInt() and 0xffff
  if (count !in 1..minOf(64, (bytes.size - 6) / 16)) return null
  val entries = (0 until count).map { 6 + 16 * it }.sortedBy {
   val width = (bytes[it].toInt() and 0xff).let { side -> if (side == 0) 256 else side }
   kotlin.math.abs(width - 128)
  }
  for (entry in entries) {
   val size = ico.getInt(entry + 8)
   val start = ico.getInt(entry + 12)
   if (start < 6 + 16 * count || size < 8 || start > bytes.size - size) continue
   val image = if ((bytes[start].toInt() and 0xff) == 0x89 && ico.getInt(start + 1) == 0x0d474e50)
    decodeRaster(bytes.copyOfRange(start, start + size))
   else decodeDib(ico, start, size)
   if (image != null) return image
  }
  return null
 }

 /** Classic 32-bit Windows favicon frames are bottom-up BGRA with an optional 1-bit mask. */
 private fun decodeDib(ico: ByteBuffer, start: Int, size: Int): Bitmap? {
  if (size < 40 || ico.getInt(start) != 40 || ico.getInt(start + 16) != 0) return null
  val width = ico.getInt(start + 4)
  val doubledHeight = ico.getInt(start + 8)
  if (width !in 1..256 || doubledHeight !in 2..512 || doubledHeight % 2 != 0 ||
   ico.getShort(start + 12).toInt() != 1 || ico.getShort(start + 14).toInt() != 32) return null
  val height = doubledHeight / 2
  val pixelBytes = width * height * 4
  if (size < 40 + pixelBytes) return null
  val maskStride = (width + 31) / 32 * 4
  val hasMask = size >= 40 + pixelBytes + maskStride * height
  val pixels = IntArray(width * height)
  for (y in 0 until height) {
   val source = start + 40 + (height - 1 - y) * width * 4
   for (x in 0 until width) pixels[y * width + x] = ico.getInt(source + x * 4)
  }
  if (pixels.none { it ushr 24 != 0 }) {
   for (y in 0 until height) for (x in 0 until width) {
    val mask = start + 40 + pixelBytes + (height - 1 - y) * maskStride
    val transparent = hasMask && (ico.get(mask + x / 8).toInt() and (0x80 shr (x % 8))) != 0
    if (!transparent) pixels[y * width + x] = pixels[y * width + x] or (0xff shl 24)
   }
  }
  return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
 }

 private fun save(ctx: Context, host: String, bitmap: Bitmap) {
  val target = cacheFile(ctx.filesDir, host)
  target.parentFile?.mkdirs()
  val file = AtomicFile(target)
  val stream = file.startWrite()
  try {
   check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
   file.finishWrite(stream)
  } catch (e: Exception) {
   file.failWrite(stream)
   throw e
  }
 }

 private val locks = List(16) { Any() }
 private val retryAfter = android.util.LruCache<String, Long>(256)

 fun load(ctx: Context, host: String): Bitmap? = synchronized(locks[(host.hashCode() and Int.MAX_VALUE) % locks.size]) {
  cached(ctx, host)?.let {
   if (!cacheFile(ctx.filesDir, host).isFile) runCatching { save(ctx, host, it) }
   return@synchronized it
  }
  if ((retryAfter.get(host) ?: 0L) > android.os.SystemClock.elapsedRealtime()) return@synchronized null
  refreshLocked(ctx, host)
 }

 fun refresh(ctx: Context, host: String): Bitmap? = synchronized(locks[(host.hashCode() and Int.MAX_VALUE) % locks.size]) {
  refreshLocked(ctx, host)
 }

 private fun refreshLocked(ctx: Context, host: String): Bitmap? = runCatching {
  val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
  val origins = listOf(URL("https://$host/"), URL("https://www.$host/"))
  val attempted = mutableSetOf<String>()
  for (origin in origins) {
   val page = download(origin, host, 262144, deadline)
   val candidates = page?.let(::iconLinks).orEmpty() + listOf(
    URL(origin, "/favicon.ico"), URL(origin, "/favicon.png"), URL(origin, "/apple-touch-icon.png")
   )
   for (url in candidates) {
    if (!attempted.add(url.toExternalForm())) continue
    val response = download(url, host, 524288, deadline) ?: continue
    val bitmap = decodeIcon(response.bytes) ?: continue
    save(ctx, host, bitmap)
    retryAfter.remove(host)
    return@runCatching bitmap
   }
  }
  retryAfter.put(host, android.os.SystemClock.elapsedRealtime() + 300_000)
  null
 }.getOrNull()
}
