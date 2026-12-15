package com.hfcaller

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-bound record protection. A missing key on read is an error, never a plaintext fallback. */
internal class LocalRecordCipher(namespace:String) {
    internal val alias="hfcaller-record-v1-"+MessageDigest.getInstance("SHA-256")
        .digest(namespace.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    private val domain=namespace
    private var observedKey=false
    private fun aad(parts:Array<out String>):ByteArray=ByteArrayOutputStream().also{out->
        DataOutputStream(out).use{
            it.writeUTF("HF_Caller local record v1")
            it.writeUTF(domain);it.writeInt(parts.size);parts.forEach(it::writeUTF)
        }
    }.toByteArray()
    private fun key(create:Boolean):SecretKey=synchronized(keyLock){
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        val existing=store.getKey(alias,null)
        if(existing!=null){
            observedKey=true
            return@synchronized existing as SecretKey
        }
        check(create && !observedKey){"Local storage key unavailable"}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        generator.generateKey().also{observedKey=true}
    }
    fun requireExistingKey(){key(false)}
    fun seal(plain:ByteArray,vararg parts:String):ByteArray {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        require(cipher.iv.size==12)
        cipher.updateAAD(aad(parts))
        return byteArrayOf(1)+cipher.iv+cipher.doFinal(plain)
    }
    fun open(packed:ByteArray,vararg parts:String):ByteArray {
        require(packed.size>=29 && packed[0]==1.toByte())
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,packed.copyOfRange(1,13)))
        cipher.updateAAD(aad(parts))
        return cipher.doFinal(packed,13,packed.size-13)
    }
    companion object {private val keyLock=Any()}
}
