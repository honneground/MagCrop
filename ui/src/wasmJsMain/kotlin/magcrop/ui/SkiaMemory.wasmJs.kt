@file:OptIn(ExperimentalWasmJsInterop::class, UnsafeWasmMemoryApi::class)

package magcrop.ui

import kotlin.math.min
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import org.jetbrains.skia.Bitmap

private const val BLOCK = 1 shl 16

/** Skia has its own memory. Whole blocks go through the memory of the app, because calls for single values take seconds for a photo. */
internal actual fun Bitmap.readInts(): IntArray = withScopedMemoryAllocator { allocator ->
    val from = checkNotNull(peekPixels()).addr
    val target = IntArray(width * height)
    val block = allocator.allocate(BLOCK * 4)
    for (start in target.indices step BLOCK) {
        val count = min(BLOCK, target.size - start)
        copyMemory(Skiko, from + start * 4, wasmMemory, block.address.toInt(), count * 4)
        for (i in 0 until count) target[start + i] = (block + i * 4).loadInt()
    }
    target
}

@JsModule("./skiko.mjs")
private external object Skiko : JsAny

private fun copyMemory(skiko: JsAny, from: Int, memory: JsAny, to: Int, bytes: Int): Unit =
    js("new Uint8Array(memory.buffer, to, bytes).set(new Uint8Array(skiko.loadedWasm._.memory.buffer, from, bytes))")
