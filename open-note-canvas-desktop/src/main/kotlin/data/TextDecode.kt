package data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Decodes preview text: UTF-8 (BOM stripped) -> GB18030 -> UTF-8 with replacement. */
fun decodeTextBytes(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
    val data = if (start > 0) bytes.copyOfRange(start, bytes.size) else bytes
    strictDecode(data, Charsets.UTF_8)?.let { return it }
    strictDecode(data, Charset.forName("GB18030"))?.let { return it }
    return String(data, Charsets.UTF_8)
}

private fun strictDecode(bytes: ByteArray, charset: Charset): String? = runCatching {
    val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    decoder.decode(ByteBuffer.wrap(bytes)).toString()
}.getOrNull()
