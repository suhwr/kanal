package com.suhwr.kuronime

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encrypted API answer: server public key [k], nonce [n] and ciphertext [c], all base64url. */
data class Envelope(val v: Int = 0, val k: String = "", val n: String = "", val c: String = "") {
    fun isSealed(): Boolean = v == 1 && k.isNotBlank() && n.isNotBlank() && c.isNotBlank()
}

/**
 * The site's response encryption: the client sends a P-256 public key, the server answers with
 * ECDH + HKDF-SHA256 (salt = client key, info = "<namespace>-response-v1:<purpose>") + AES-256-GCM
 * (additional data = "v1:<purpose>").
 */
class KuroCrypto(private val namespace: String) {
    private val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val params: ECParameterSpec = (keyPair.public as ECPublicKey).params
    val publicRaw: ByteArray = encodePoint(keyPair.public as ECPublicKey)
    val publicKey: String = b64(publicRaw)

    fun decrypt(e: Envelope, purpose: String): String {
        val peer = decodePoint(unb64(e.k), params)
        val shared = KeyAgreement.getInstance("ECDH").run { init(keyPair.private); doPhase(peer, true); generateSecret() }
        val key = hkdf(shared, publicRaw, "$namespace-response-v1:$purpose".toByteArray(), 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(e.n)))
        cipher.updateAAD("v1:$purpose".toByteArray())
        return String(cipher.doFinal(unb64(e.c)))
    }

    /** Decrypts a v1 sealed envelope, or returns [raw] unchanged when the answer is already plain JSON. */
    fun decryptOrPlain(raw: String, purpose: String): String {
        val env = runCatching { KuronimeParser.mapper.readValue(raw, Envelope::class.java) }.getOrNull()
        return if (env != null && env.isSealed()) decrypt(env, purpose) else raw
    }

    companion object {
        fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trimEnd('='))

        private fun fixed(n: BigInteger): ByteArray {
            val b = n.toByteArray()
            return when {
                b.size == 32 -> b
                b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
                else -> ByteArray(32 - b.size) + b
            }
        }

        fun encodePoint(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

        fun decodePoint(raw: ByteArray, params: ECParameterSpec): java.security.PublicKey {
            require(raw.size == 65 && raw[0] == 4.toByte()) { "expected an uncompressed P-256 point" }
            val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
            return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
        }

        /** RFC 5869 HKDF with HMAC-SHA256. */
        fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            var block = ByteArray(0)
            var out = ByteArray(0)
            var i = 1
            while (out.size < length) {
                mac.update(block); mac.update(info); mac.update(i.toByte())
                block = mac.doFinal()
                out += block
                i++
            }
            return out.copyOf(length)
        }
    }
}
