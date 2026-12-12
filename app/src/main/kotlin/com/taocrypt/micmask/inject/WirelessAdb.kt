package com.taocrypt.micmask.inject

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.taocrypt.micmask.Prefs
import com.taocrypt.micmask.tr
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.flow.MutableSharedFlow

/** Uses the phone's paired Wireless debugging service over loopback. */
internal object WirelessAdb {
    private const val HOST = "127.0.0.1"
    private const val KEY_ALIAS = "micmask-wireless-debugging-rsa"
    private const val PAIRED = "wireless_adb_paired"

    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    val pairingChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var manager: AbsAdbConnectionManager? = null

    fun isPaired(context: Context): Boolean = supported && Prefs.main(context).getBoolean(PAIRED, false)

    @Synchronized
    fun pair(context: Context, code: String) {
        check(supported)
        require(code.length == 6 && code.all { it in '0'..'9' })
        val port = discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING)
            ?: throw IOException(tr("没找到配对服务。请保持系统配对码窗口打开，再从通知提交。"))
        val client = client()
        client.disconnect()
        if (!client.pair(HOST, port, code)) throw IOException(tr("无线调试配对失败，请获取新的配对码再试。"))
        Prefs.main(context).edit().putBoolean(PAIRED, true).apply()
        pairingChanges.tryEmit(Unit)
    }

    fun execute(context: Context, command: String): String {
        val stream = synchronized(this) {
            val client = client()
            if (!client.isConnected) {
                client.disconnect()
                val port = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT)
                    ?: throw IOException(tr("无线调试未连接。请开启无线调试并连接 Wi-Fi。"))
                try {
                    check(client.connect(HOST, port))
                } catch (e: Exception) {
                    runCatching { client.disconnect() }
                    if (e is AdbPairingRequiredException || e is AdbAuthenticationFailedException) {
                        Prefs.main(context).edit().remove(PAIRED).apply()
                        pairingChanges.tryEmit(Unit)
                        throw IOException(tr("无线调试配对已失效，请重新配对。"), e)
                    }
                    throw e
                }
            }
            client.openStream("shell:$command")
        }
        return stream.use {
            it.openInputStream().bufferedReader().use { reader ->
                val output = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val read = try {
                        reader.read(buffer)
                    } catch (e: IOException) {
                        // LibADB reports a closed shell stream as an exception instead of EOF.
                        if (!it.isClosed || e.cause != null || e.message != "Stream closed.") throw e
                        break
                    }
                    if (read < 0) break
                    output.append(buffer, 0, read)
                }
                output.toString().trim()
            }
        }
    }

    private fun client(): AbsAdbConnectionManager {
        manager?.let { return it }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val parameters = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setCertificateSubject(X500Principal("CN=MicMask"))
                .setKeySize(2048)
                // Conscrypt encodes TLS signatures before calling the keystore's raw RSA operation.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(parameters)
                generateKeyPair()
            }
        }
        val key = keyStore.getEntry(KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
        return object : AbsAdbConnectionManager() {
            override fun getPrivateKey() = key.privateKey
            override fun getCertificate() = key.certificate
            override fun getDeviceName() = "MicMask"
        }.apply {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(5, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)
            manager = this
        }
    }

    private fun discover(context: Context, type: String): Int? {
        val port = AtomicInteger()
        val found = CountDownLatch(1)
        val discovery = AdbMdns(context, type) { _, resolvedPort ->
            // AdbMdns only reports services hosted by a local network interface.
            if (resolvedPort in 1..65535 && port.compareAndSet(0, resolvedPort)) found.countDown()
        }
        discovery.start()
        return try {
            if (found.await(4, TimeUnit.SECONDS)) port.get() else null
        } finally {
            runCatching { discovery.stop() }
        }
    }
}
