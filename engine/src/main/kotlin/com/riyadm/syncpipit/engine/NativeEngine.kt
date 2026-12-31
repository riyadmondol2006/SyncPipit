package com.riyadm.syncpipit.engine

/**
 * libsyncpipit.so, see src/main/go. Text crosses as UTF-8 bytes. Only [NativeTransport] may call this:
 * the environment has to be set before the library is loaded.
 */
internal object NativeEngine {
    /** Returns null on success, otherwise an error text. */
    external fun init(options: ByteArray): ByteArray?

    /** Blocks until the call is done. [status] receives an HTTP-like code. */
    external fun rpc(method: ByteArray, input: ByteArray, status: IntArray): ByteArray
}
