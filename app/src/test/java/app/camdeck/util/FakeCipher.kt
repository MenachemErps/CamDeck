package app.camdeck.util

/** A stand-in for the Keystore in tests: reversible, and its first byte changes with every call, like a real random start value. */
class FakeCipher(private val failEncrypt: Boolean = false, private val failDecrypt: Boolean = false) : SecretCipher {
    var encryptCalls = 0
        private set

    override fun encrypt(plain: ByteArray): ByteArray {
        if (failEncrypt) throw IllegalStateException("no key")
        encryptCalls++
        return byteArrayOf(encryptCalls.toByte()) + ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        if (failDecrypt || blob.isEmpty()) throw IllegalStateException("no key")
        return ByteArray(blob.size - 1) { (blob[it + 1].toInt() xor 0x5A).toByte() }
    }
}
