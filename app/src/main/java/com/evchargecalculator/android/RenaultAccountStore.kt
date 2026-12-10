package com.evchargecalculator.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The signed-in Renault account as shown in the app. */
data class RenaultAccount(
    val email: String,
    val session: RenaultSession,
    val vehicles: List<RenaultVehicle>,
    val selectedVin: String
) {
    val selectedVehicle: RenaultVehicle?
        get() = vehicles.firstOrNull { it.vin == selectedVin }
}

/**
 * Persists the Renault account in its own preferences file, which is excluded from backups.
 * The Gigya login token works like a password, so it is encrypted with a key held in the
 * Android Keystore; the password itself is never stored.
 */
class RenaultAccountStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): RenaultAccount? {
        val token = preferences.getString(KEY_TOKEN, null)?.let(::decrypt) ?: return null
        val vins = preferences.getString(KEY_VINS, null)?.split(SEPARATOR).orEmpty()
        val labels = preferences.getString(KEY_LABELS, null)?.split(SEPARATOR).orEmpty()
        val vehicles = vins.zip(labels).filter { it.first.isNotEmpty() }.map { (vin, label) ->
            // Labels saved by 1.3 could end in " · " when the car had no registration number.
            val cleaned = label.split("·").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
            RenaultVehicle(vin, cleaned.ifEmpty { vin })
        }
        val session = RenaultSession(
            loginToken = token,
            personId = preferences.getString(KEY_PERSON, null) ?: return null,
            accountId = preferences.getString(KEY_ACCOUNT, null) ?: return null,
            country = preferences.getString(KEY_COUNTRY, null) ?: return null
        )
        return RenaultAccount(
            email = preferences.getString(KEY_EMAIL, "") ?: "",
            session = session,
            vehicles = vehicles,
            selectedVin = preferences.getString(KEY_VIN, null) ?: vehicles.firstOrNull()?.vin ?: return null
        )
    }

    fun save(account: RenaultAccount) {
        preferences.edit()
            .putString(KEY_TOKEN, encrypt(account.session.loginToken))
            .putString(KEY_PERSON, account.session.personId)
            .putString(KEY_ACCOUNT, account.session.accountId)
            .putString(KEY_COUNTRY, account.session.country)
            .putString(KEY_EMAIL, account.email)
            .putString(KEY_VINS, account.vehicles.joinToString(SEPARATOR) { it.vin })
            .putString(KEY_LABELS, account.vehicles.joinToString(SEPARATOR) { it.label.replace(SEPARATOR, " ") })
            .putString(KEY_VIN, account.selectedVin)
            .apply()
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    /** Returns null if the value cannot be decrypted, for example after the key was lost. */
    private fun decrypt(stored: String): String? = runCatching {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, bytes, 0, IV_LENGTH)
        )
        String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        /** Must match the exclusions in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val PREFS_NAME = "renault_account"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "renault_login_token"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val SEPARATOR = "\n"
        private const val KEY_TOKEN = "loginToken"
        private const val KEY_PERSON = "personId"
        private const val KEY_ACCOUNT = "accountId"
        private const val KEY_COUNTRY = "country"
        private const val KEY_EMAIL = "email"
        private const val KEY_VINS = "vehicleVins"
        private const val KEY_LABELS = "vehicleLabels"
        private const val KEY_VIN = "selectedVin"
    }
}
