package com.gydlab.gydfile.core.vault

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts files for the vault in 64 KB pieces with AES-GCM, so big files never need to sit in
 * memory and a cut-off or changed file is refused. The file's real name is encrypted in the header.
 *
 * Layout: "GYDV1", 8-byte random prefix, encrypted name, then pieces. Each piece's nonce is the
 * prefix plus its number, and its last-piece flag is part of what is checked.
 */
object VaultCrypto {
    private const val MAGIC = "GYDV1"
    private const val CHUNK = 64 * 1024
    private const val NAME_INDEX = -1
    private const val LAST_BIT = 0x40000000

    private fun nonce(prefix: ByteArray, index: Int) = ByteBuffer.allocate(12).put(prefix).putInt(index).array()

    private fun cipher(mode: Int, key: SecretKey, prefix: ByteArray, index: Int, last: Boolean) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce(prefix, index)))
            updateAAD(byteArrayOf(if (last) 1 else 0))
        }

    fun encrypt(input: InputStream, output: OutputStream, key: SecretKey, name: String) {
        val prefix = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val out = DataOutputStream(output)
        out.write(MAGIC.toByteArray())
        out.write(prefix)
        val encName = cipher(Cipher.ENCRYPT_MODE, key, prefix, NAME_INDEX, true).doFinal(name.toByteArray())
        out.writeInt(encName.size); out.write(encName)
        var buf = ByteArray(CHUNK)
        var next = ByteArray(CHUNK)
        var n = readFull(input, buf)
        var index = 0
        while (true) {
            val m = if (n == CHUNK) readFull(input, next) else 0
            val last = m == 0
            val enc = cipher(Cipher.ENCRYPT_MODE, key, prefix, index, last).doFinal(buf, 0, n)
            out.writeInt(if (last) enc.size or LAST_BIT else enc.size); out.write(enc)
            if (last) break
            index++
            val t = buf; buf = next; next = t; n = m
        }
        out.flush()
    }

    /** Decrypts into [output] and returns the file's real name. */
    fun decrypt(input: InputStream, output: OutputStream, key: SecretKey): String {
        val inp = DataInputStream(input)
        val (prefix, name) = readHeader(inp, key)
        var index = 0
        while (true) {
            val head = try { inp.readInt() } catch (e: java.io.EOFException) { throw IOException("The vault file is cut short") }
            val last = head and LAST_BIT != 0
            val size = head and LAST_BIT.inv()
            if (size < 16 || size > CHUNK + 16) throw IOException("The vault file is damaged")
            val enc = ByteArray(size)
            try { inp.readFully(enc) } catch (e: java.io.EOFException) { throw IOException("The vault file is cut short") }
            val plain = try { cipher(Cipher.DECRYPT_MODE, key, prefix, index, last).doFinal(enc) } catch (e: Exception) { throw IOException("The vault file was changed or the key is wrong") }
            output.write(plain)
            if (last) break
            index++
        }
        output.flush()
        return name
    }

    /** Reads only the real name. */
    fun nameOf(input: InputStream, key: SecretKey): String = readHeader(DataInputStream(input), key).second

    private fun readHeader(inp: DataInputStream, key: SecretKey): Pair<ByteArray, String> {
        val magic = ByteArray(5); inp.readFully(magic)
        if (String(magic) != MAGIC) throw IOException("Not a GydFile vault file")
        val prefix = ByteArray(8); inp.readFully(prefix)
        val len = inp.readInt()
        if (len < 16 || len > 4096) throw IOException("The vault file is damaged")
        val enc = ByteArray(len); inp.readFully(enc)
        val name = try { String(cipher(Cipher.DECRYPT_MODE, key, prefix, NAME_INDEX, true).doFinal(enc)) } catch (e: Exception) { throw IOException("The key is wrong") }
        return prefix to name
    }

    private fun readFull(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) { val n = input.read(buf, total, buf.size - total); if (n < 0) break; total += n }
        return total
    }
}

/** Key from a vault PIN or password (PBKDF2, 210k rounds), for vaults that don't use the phone's keystore. */
object VaultKeys {
    fun fromPassword(password: CharArray, salt: ByteArray, rounds: Int = 210_000): SecretKey {
        val spec = javax.crypto.spec.PBEKeySpec(password, salt, rounds, 256)
        val bytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return javax.crypto.spec.SecretKeySpec(bytes, "AES")
    }
    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
}
