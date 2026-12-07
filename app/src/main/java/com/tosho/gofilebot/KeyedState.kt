package com.tosho.gofilebot

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf

/**
 * A map where every key is its own Compose state.
 *
 * mutableStateMapOf() is one state object: reading any key subscribes to the whole map, so one
 * write (e.g. a row's lookup finishing) recomposes every row on screen. Here a write only
 * recomposes the rows that read that key. Use from the main thread only.
 */
@Stable
class KeyedState<K, V : Any> {
    private val states = HashMap<K, MutableState<V?>>()

    private fun state(key: K): MutableState<V?> = states.getOrPut(key) { mutableStateOf(null) }

    operator fun get(key: K): V? = state(key).value

    operator fun set(key: K, value: V) {
        state(key).value = value
    }

    fun remove(key: K) {
        states[key]?.value = null
    }

    /** Empties every key. The state objects stay so rows already reading them are told. */
    fun clear() {
        states.values.forEach { it.value = null }
    }
}
