package com.example.shopnotes

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/*
 * Password-encrypted backups.
 *
 * The password is turned into a 256-bit AES key with PBKDF2 (many rounds of SHA-256, so guessing passwords
 * is slow). The backup zip is then encrypted with AES-GCM in 1 MB chunks. GCM checks every chunk, so a wrong
 * password or a damaged/edited file is detected instead of restoring garbage. Chunks keep memory low: a
 * backup with hundreds of photos is never held in memory all at once.
 *
 * File layout (think of it like a table with a header row, then one row per chunk):
 *   header : "SNENC1" | iterations (int) | salt (16 bytes) | nonce prefix (8 bytes)
 *   chunk  : last flag (1 byte) | ciphertext length (int) | ciphertext (includes the 16-byte GCM tag)
 * Each chunk's nonce is the prefix + its chunk number, and the header and last flag are authenticated too,
 * so chunks can't be reordered, dropped or cut off without the restore failing.
 */
object BackupCrypto {
    private val MAGIC = "SNENC1".toByteArray(Charsets.US_ASCII)
    private const val ITERATIONS = 600_000
    private const val CHUNK = 1 shl 20 // 1 MB of plaintext per chunk
    private const val TAG_BITS = 128
    const val MIN_PASSWORD = 8

    class WrongPassword : Exception("Wrong password, or the file is damaged")
    class NeedsPassword : Exception("This backup is encrypted. Enter its password.")

    class Header(val iterations: Int, val salt: ByteArray, val prefix: ByteArray) {
        val bytes: ByteArray = ByteBuffer.allocate(MAGIC.size + 4 + salt.size + prefix.size)
            .put(MAGIC).putInt(iterations).put(salt).put(prefix).array()
    }

    /** True if the first bytes of a file are an encrypted backup's header. */
    fun isEncrypted(first: ByteArray): Boolean =
        first.size >= MAGIC.size && first.copyOf(MAGIC.size).contentEquals(MAGIC)

    fun key(password: CharArray, h: Header): SecretKey {
        val spec = PBEKeySpec(password, h.salt, h.iterations, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Reads the header from the start of an encrypted backup. */
    fun readHeader(input: InputStream): Header {
        val d = DataInputStream(input)
        val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
        if (!magic.contentEquals(MAGIC)) error("This is not an encrypted ShopNotes backup")
        val iterations = d.readInt()
        if (iterations !in 10_000..10_000_000) error("This backup's header is damaged")
        val salt = ByteArray(16).also { d.readFully(it) }
        val prefix = ByteArray(8).also { d.readFully(it) }
        return Header(iterations, salt, prefix)
    }

    private fun nonce(h: Header, counter: Int): ByteArray =
        ByteBuffer.allocate(12).put(h.prefix).putInt(counter).array()

    private fun aad(h: Header, last: Boolean): ByteArray = h.bytes + byteArrayOf(if (last) 1 else 0)

    /** Wraps out so everything written to it is encrypted with the password. Closing it finishes the file. */
    fun encrypting(out: OutputStream, password: CharArray): OutputStream {
        val rnd = SecureRandom()
        val h = Header(ITERATIONS, ByteArray(16).also(rnd::nextBytes), ByteArray(8).also(rnd::nextBytes))
        val k = key(password, h)
        out.write(h.bytes)
        return EncryptingStream(DataOutputStream(out), h, k)
    }

    /** Wraps input (already past the header) so reads return the decrypted backup. */
    fun decrypting(input: InputStream, h: Header, k: SecretKey): InputStream =
        DecryptingStream(DataInputStream(input), h, k)

    private class EncryptingStream(val out: DataOutputStream, val h: Header, val k: SecretKey) : OutputStream() {
        private val buf = ByteArray(CHUNK)
        private var pos = 0
        private var counter = 0
        private var closed = false

        // A full buffer is only sent once more data arrives, so the chunk sent by close() is always the last.
        override fun write(b: Int) {
            if (pos == CHUNK) emit(false)
            buf[pos++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var left = len
            while (left > 0) {
                if (pos == CHUNK) emit(false)
                val n = minOf(left, CHUNK - pos)
                System.arraycopy(b, o, buf, pos, n)
                pos += n; o += n; left -= n
            }
        }

        private fun emit(last: Boolean) {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce(h, counter++)))
            c.updateAAD(aad(h, last))
            val ct = c.doFinal(buf, 0, pos)
            out.writeByte(if (last) 1 else 0)
            out.writeInt(ct.size)
            out.write(ct)
            pos = 0
        }

        override fun flush() = out.flush()

        override fun close() {
            if (closed) return
            closed = true
            emit(true)
            out.close()
        }
    }

    private class DecryptingStream(val input: DataInputStream, val h: Header, val k: SecretKey) : InputStream() {
        private var chunk = ByteArray(0)
        private var pos = 0
        private var counter = 0
        private var done = false

        /** Loads the next chunk. Returns false at the end of the backup. */
        private fun fill(): Boolean {
            while (pos >= chunk.size) {
                if (done) return false
                val flag = try { input.readUnsignedByte() } catch (e: EOFException) { error("This backup is incomplete (cut off)") }
                if (flag > 1) error("This backup is damaged")
                val len = input.readInt()
                if (len < 16 || len > CHUNK + 16) error("This backup is damaged")
                val ct = ByteArray(len).also { input.readFully(it) }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce(h, counter)))
                c.updateAAD(aad(h, flag == 1))
                chunk = try { c.doFinal(ct) } catch (e: AEADBadTagException) {
                    // The first chunk failing almost always means the password is wrong.
                    if (counter == 0) throw WrongPassword() else error("This backup is damaged")
                }
                counter++
                pos = 0
                if (flag == 1) {
                    done = true
                    if (input.read() != -1) error("This backup has extra data at the end")
                }
            }
            return true
        }

        override fun read(): Int = if (fill()) chunk[pos++].toInt() and 0xFF else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val n = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() = input.close()
    }
}
