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

 private fun download(url: URL, host: String, max: Int, redirects: Int = 0): Response? = try {
  request(url, host, max, redirects)
 } catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }

 private fun request(url: URL, host: String, max: Int, redirects: Int): Response? {
  if (url.protocol != "https" || url.host.lowercase(Locale.ROOT) !in listOf(host, "www.$host") || url.userInfo != null || url.port !in listOf(-1, 443) || !publicHost(url.host) || redirects > 3) return null
  val c = url.openConnection() as HttpURLConnection
  try {
   c.connectTimeout = 5000; c.readTimeout = 5000; c.instanceFollowRedirects = false
   c.setRequestProperty("User-Agent", "Recurio/0.1 (website icon)")
   val status = c.responseCode
   if (status in 300..399) return c.getHeaderField("Location")?.let { download(URL(url, it), host, max, redirects + 1) }
   if (status != 200 || c.contentLength > max) return null
   return c.inputStream.use { input ->
    val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
    while (output.size() <= max) { val count = input.read(buffer, 0, minOf(buffer.size, max + 1 - output.size())); if (count < 0) break; output.write(buffer, 0, count) }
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
   if ((bytes[start].toInt() and 0xff) != 0x89 || ico.getInt(start + 1) != 0x0d474e50) continue
   decodeRaster(bytes.copyOfRange(start, start + size))?.let { return it }
  }
  return null
 }

 private val locks = List(16) { Any() }
 private val retryAfter = android.util.LruCache<String, Long>(256)

 fun load(ctx: Context, host: String): Bitmap? = synchronized(locks[(host.hashCode() and Int.MAX_VALUE) % locks.size]) {
  cached(ctx, host)?.let { return@synchronized it }
  if ((retryAfter.get(host) ?: 0L) > android.os.SystemClock.elapsedRealtime()) return@synchronized null
  refreshLocked(ctx, host)
 }

 fun refresh(ctx: Context, host: String): Bitmap? = synchronized(locks[(host.hashCode() and Int.MAX_VALUE) % locks.size]) {
  refreshLocked(ctx, host)
 }

 private fun refreshLocked(ctx: Context, host: String): Bitmap? = runCatching {
  val origins = listOf(URL("https://$host/"), URL("https://www.$host/"))
  val attempted = mutableSetOf<String>()
  for (origin in origins) {
   val page = download(origin, host, 262144)
   val candidates = page?.let(::iconLinks).orEmpty() + listOf(
    URL(origin, "/favicon.ico"), URL(origin, "/favicon.png"), URL(origin, "/apple-touch-icon.png")
   )
   for (url in candidates) {
    if (!attempted.add(url.toExternalForm())) continue
    val response = download(url, host, 524288) ?: continue
    val bitmap = decodeIcon(response.bytes) ?: continue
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
    retryAfter.remove(host)
    return@runCatching bitmap
   }
  }
  retryAfter.put(host, android.os.SystemClock.elapsedRealtime() + 300_000)
  null
 }.getOrNull()
}
