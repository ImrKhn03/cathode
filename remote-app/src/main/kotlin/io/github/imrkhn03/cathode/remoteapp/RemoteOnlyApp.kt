package io.github.imrkhn03.cathode.remoteapp

import android.app.Application
import io.github.imrkhn03.cathode.remote.RemoteRuntime
import io.github.imrkhn03.cathode.remote.RemoteRuntimeOwner

class RemoteOnlyApp : Application(), RemoteRuntimeOwner {
    override val remote: RemoteRuntime by lazy { RemoteRuntime(this) }
}
