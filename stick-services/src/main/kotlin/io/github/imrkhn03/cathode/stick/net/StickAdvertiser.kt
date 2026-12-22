package io.github.imrkhn03.cathode.stick.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.imrkhn03.cathode.protocol.PROTOCOL_VERSION
import io.github.imrkhn03.cathode.protocol.SERVICE_TYPE

class StickAdvertiser(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var announced: Triple<String, String, Int>? = null

    @Synchronized
    fun start(id: String, name: String, port: Int) {
        val wanted = Triple(id, name, port)
        if (announced == wanted) return
        stop()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute(ATTRIBUTE_ID, id)
            setAttribute(ATTRIBUTE_VERSION, PROTOCOL_VERSION.toString())
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        registration = listener
        announced = wanted
    }

    @Synchronized
    fun stop() {
        registration?.let {
            try {
                nsd.unregisterService(it)
            } catch (_: IllegalArgumentException) {
            }
        }
        registration = null
        announced = null
    }

    companion object {
        const val ATTRIBUTE_ID = "id"
        const val ATTRIBUTE_VERSION = "v"
    }
}
