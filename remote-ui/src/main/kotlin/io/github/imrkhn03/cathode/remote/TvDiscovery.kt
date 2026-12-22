package io.github.imrkhn03.cathode.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.imrkhn03.cathode.protocol.SERVICE_TYPE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class FoundTv(val name: String, val host: String, val port: Int, val stickId: String)

class TvDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val state = MutableStateFlow<List<FoundTv>>(emptyList())
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null

    val found: StateFlow<List<FoundTv>> get() = state

    @Synchronized
    fun start() {
        if (listener != null) return
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) = enqueue(info)
            override fun onServiceLost(info: NsdServiceInfo) {
                state.update { tvs -> tvs.filterNot { it.name == info.serviceName } }
            }
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
        listener = discovery
    }

    @Synchronized
    fun stop() {
        listener?.let {
            try {
                nsd.stopServiceDiscovery(it)
            } catch (_: IllegalArgumentException) {
            }
        }
        listener = null
        waiting.clear()
        state.value = emptyList()
    }

    /** The platform resolves one service at a time, so found services queue up. */
    @Synchronized
    private fun enqueue(info: NsdServiceInfo) {
        waiting.addLast(info)
        resolveNext()
    }

    @Synchronized
    private fun resolveNext() {
        if (resolving) return
        val next = waiting.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = finished()

            override fun onServiceResolved(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val host = info.host?.hostAddress
                if (host != null) {
                    val tv = FoundTv(
                        name = info.serviceName,
                        host = host,
                        port = info.port,
                        stickId = info.attributes[ATTRIBUTE_ID]?.decodeToString().orEmpty(),
                    )
                    state.update { tvs -> tvs.filterNot { it.name == tv.name } + tv }
                }
                finished()
            }
        })
    }

    @Synchronized
    private fun finished() {
        resolving = false
        resolveNext()
    }

    private companion object {
        const val ATTRIBUTE_ID = "id"
    }
}
