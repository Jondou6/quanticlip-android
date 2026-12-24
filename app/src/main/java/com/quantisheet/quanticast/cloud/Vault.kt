package com.quantisheet.quanticast.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the sign-ins encrypted with a key that never leaves this device's keystore. */
class Vault(context: Context) : Dropbox.Store {
    private val sp = context.getSharedPreferences("quanticlip-cloud", Context.MODE_PRIVATE)

    override var refreshToken: String?
        get() = sp.getString("refresh", null)?.let(::open)
        set(v) { sp.edit().putString("refresh", v?.let(::seal)).commit() }

    override var teamRoot: String?
        get() = sp.getString("teamRoot", null)
        set(v) { sp.edit().putString("teamRoot", v).commit() }

    var quantiLinkServer: String?
        get() = sp.getString("qlServer", null)
        set(v) { sp.edit().putString("qlServer", v).commit() }
    var quantiLinkKey: String?
        get() = sp.getString("qlKey", null)?.let(::open)
        set(v) { sp.edit().putString("qlKey", v?.let(::seal)).commit() }

    /** The access to Box or ShareFile. */
    fun access(p: Place): Access? = sp.getString("access-${p.id}", null)?.let(::open)?.let(Access::of)
    fun access(p: Place, a: Access?) { sp.edit().putString("access-${p.id}", a?.let { seal(it.text()) }).commit() }

    /** The sign-in under way, kept because Android may close QuantiClip while the browser is in front. */
    var verifier: String?
        get() = sp.getString("verifier", null)?.let(::open)
        set(v) { sp.edit().putString("verifier", v?.let(::seal)).commit() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun seal(text: String): String {
        val c = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    /** Null when the key is gone (a reset keystore), which reads as signed out. */
    private fun open(sealed: String): String? = try {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        String(Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }.doFinal(b, 12, b.size - 12))
    } catch (e: GeneralSecurityException) { Log.w("QuantiClip", "the saved sign-in can't be read", e); null }

    private companion object { const val ALIAS = "quanticlip-cloud"; const val AES = "AES/GCM/NoPadding" }
}
