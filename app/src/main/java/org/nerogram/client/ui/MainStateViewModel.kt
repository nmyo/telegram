package org.nerogram.client.ui

import androidx.lifecycle.ViewModel

internal class MainMemory(val account: Int) {
    val drafts = mutableMapOf<Long, String>()
    var settingsTitle: String? = null
    var fromProfile = false
    var listAnchor: Pair<Long, Int>? = null
}

/** Retains MainActivity's transient UI state across configuration changes. */
internal class MainStateViewModel : ViewModel() {
    var memory: MainMemory? = null
}
