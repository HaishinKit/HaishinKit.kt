package com.haishinkit.app

import androidx.lifecycle.DefaultLifecycleObserver

/** Release builds do not start the debug MCP endpoint. */
internal class DebugMcpServer : DefaultLifecycleObserver {
    companion object {
        fun attachStream(control: SampleStreamControl) = Unit

        fun detachStream(control: SampleStreamControl) = Unit

        fun attachNavigation(
            owner: Any,
            navigate: (com.haishinkit.stream.StreamSession.Mode) -> Unit,
        ) = Unit

        fun detachNavigation(owner: Any) = Unit
    }
}
