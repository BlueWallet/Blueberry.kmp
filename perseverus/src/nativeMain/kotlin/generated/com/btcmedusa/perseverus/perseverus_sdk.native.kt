

@file:Suppress("RemoveRedundantBackticks")
@file:OptIn(ExperimentalForeignApi::class)

package com.btcmedusa.perseverus

// Common helper code.
//
// Ideally this would live in a separate .kt file where it can be unittested etc
// in isolation, and perhaps even published as a re-useable package.
//
// However, it's important that the details of how this helper code works (e.g. the
// way that different builtin types are passed across the FFI) exactly match what's
// expected by the Rust code on the other side of the interface. In practice right
// now that means coming from the exact some version of `uniffi` that was used to
// compile the Rust component. The easiest way to ensure this is to bundle the Kotlin
// helpers directly inline like we're doing here.

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CValue
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.useContents
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cValue
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.usePinned
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.value
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.write
import kotlin.coroutines.resume
import platform.posix.memcpy
import kotlin.native.ref.createCleaner
import kotlinx.atomicfu.AtomicBoolean
import kotlinx.atomicfu.atomic
import kotlinx.cinterop.invoke
import okio.utf8Size


internal typealias Pointer = CPointer<out kotlinx.cinterop.CPointed>
internal val NullPointer: Pointer? = null
internal fun Pointer.toLong(): Long = rawValue.toLong()
internal fun kotlin.Long.toPointer(): Pointer = requireNotNull(this.toCPointer())


class ByteBuffer(
    internal val pointer: CPointer<kotlinx.cinterop.ByteVar>,
    internal val capacity: Int,
    internal var position: Int = 0,
) {
    fun position() = position

    fun hasRemaining() = capacity != position

    private fun checkRemaining(bytes: Int) {
        val remaining = capacity - position
        require(bytes <= remaining) { 
            "buffer is exhausted: required: $bytes, remaining: $remaining, capacity: $capacity, position: $position" 
        }
    }

    fun get(): Byte {
        checkRemaining(1)
        return pointer[position++]
    }

    fun get(bytesToRead: Int): ByteArray {
        checkRemaining(bytesToRead)
        val result = ByteArray(bytesToRead)
        if (result.isNotEmpty()) {
            result.usePinned { pinned ->
                memcpy(pinned.addressOf(0), pointer + position, bytesToRead.toULong())
            }
            position += bytesToRead
        }
        return result
    }

    fun getShort(): Short {
        checkRemaining(2)
        return (((pointer[position++].toInt() and 0xff) shl 8)
                or (pointer[position++].toInt() and 0xff)).toShort()
    }

    fun getInt(): Int {
        checkRemaining(4)
        return (((pointer[position++].toInt() and 0xff) shl 24)
                or ((pointer[position++].toInt() and 0xff) shl 16)
                or ((pointer[position++].toInt() and 0xff) shl 8)
                or (pointer[position++].toInt() and 0xff))
    }

    fun getLong(): Long {
        checkRemaining(8)
        return (((pointer[position++].toLong() and 0xffL) shl 56)
                or ((pointer[position++].toLong() and 0xffL) shl 48)
                or ((pointer[position++].toLong() and 0xffL) shl 40)
                or ((pointer[position++].toLong() and 0xffL) shl 32)
                or ((pointer[position++].toLong() and 0xffL) shl 24)
                or ((pointer[position++].toLong() and 0xffL) shl 16)
                or ((pointer[position++].toLong() and 0xffL) shl 8)
                or (pointer[position++].toLong() and 0xffL))
    }

    fun getFloat() = Float.fromBits(getInt())

    fun getDouble() = Double.fromBits(getLong())



    fun put(value: Byte) {
        checkRemaining(1)
        pointer[position++] = value
    }

    fun put(src: ByteArray) {
        checkRemaining(src.size)
        if (src.isNotEmpty()) {
            src.usePinned { pinned ->
                memcpy(pointer + position, pinned.addressOf(0), src.size.toULong())
            }
            position += src.size
        }
    }

    fun putShort(value: Short) {
        checkRemaining(2)
        pointer[position++] = (value.toInt() ushr 8 and 0xff).toByte()
        pointer[position++] = (value.toInt() and 0xff).toByte()
    }

    fun putInt(value: Int) {
        checkRemaining(4)
        pointer[position++] = (value ushr 24 and 0xff).toByte()
        pointer[position++] = (value ushr 16 and 0xff).toByte()
        pointer[position++] = (value ushr 8 and 0xff).toByte()
        pointer[position++] = (value and 0xff).toByte()
    }

    fun putLong(value: Long) {
        checkRemaining(8)
        pointer[position++] = (value ushr 56 and 0xffL).toByte()
        pointer[position++] = (value ushr 48 and 0xffL).toByte()
        pointer[position++] = (value ushr 40 and 0xffL).toByte()
        pointer[position++] = (value ushr 32 and 0xffL).toByte()
        pointer[position++] = (value ushr 24 and 0xffL).toByte()
        pointer[position++] = (value ushr 16 and 0xffL).toByte()
        pointer[position++] = (value ushr 8 and 0xffL).toByte()
        pointer[position++] = (value and 0xffL).toByte()
    }

    fun putFloat(value: Float) = putInt(value.toRawBits())

    fun putDouble(value: Double) = putLong(value.toRawBits())


    fun writeUtf8(value: String) {
        // TODO: prevent allocating a new byte array here
        put(value.encodeToByteArray())
    }
}
fun RustBuffer.setValue(array: RustBufferByValue) {
    this.data = array.data
    this.len = array.len
    this.capacity = array.capacity
}

internal object RustBufferHelper {
    fun allocValue(size: ULong = 0UL): RustBufferByValue = uniffiRustCall { status ->
        // Note: need to convert the size to a `Long` value to make this work with JVM.
        UniffiLib.INSTANCE.ffi_perseverus_sdk_rustbuffer_alloc(size.toLong(), status)
    }.also {
        if(it.data == null) {
            throw RuntimeException("RustBuffer.alloc() returned null data pointer (size=${size})")
        }
    }

    fun free(buf: RustBufferByValue) = uniffiRustCall { status ->
        UniffiLib.INSTANCE.ffi_perseverus_sdk_rustbuffer_free(buf, status)
    }
}

typealias RustBuffer = CPointer<perseverus_sdk.cinterop.RustBuffer>

var RustBuffer.capacity: Long
    get() = pointed.capacity
    set(value) { pointed.capacity = value }
var RustBuffer.len: Long
    get() = pointed.len
    set(value) { pointed.len = value }
var RustBuffer.data: Pointer?
    get() = pointed.data
    set(value) { pointed.data = value?.reinterpret() }
fun RustBuffer.asByteBuffer(): ByteBuffer? {
    require(pointed.len <= Int.MAX_VALUE) {
        val length = pointed.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(
        pointed.data?.reinterpret<kotlinx.cinterop.ByteVar>() ?: return null,
        pointed.len.toInt(),
    )
}

typealias RustBufferByValue = CValue<perseverus_sdk.cinterop.RustBuffer>
fun RustBufferByValue(
    capacity: Long,
    len: Long,
    data: Pointer?,
): RustBufferByValue {
    return cValue<perseverus_sdk.cinterop.RustBuffer> {
        this.capacity = capacity
        this.len = len
        this.data = data?.reinterpret()
    }
}
val RustBufferByValue.capacity: Long
    get() = useContents { capacity }
val RustBufferByValue.len: Long
    get() = useContents { len }
val RustBufferByValue.data: Pointer?
    get() = useContents { data }
fun RustBufferByValue.asByteBuffer(): ByteBuffer? {
    require(len <= Int.MAX_VALUE) {
        val length = len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(
        data?.reinterpret<kotlinx.cinterop.ByteVar>() ?: return null,
        len.toInt(),
    )
}

/**
 * The equivalent of the `*mut RustBuffer` type.
 * Required for callbacks taking in an out pointer.
 *
 * Size is the sum of all values in the struct.
 */
internal typealias RustBufferByReference = CPointer<perseverus_sdk.cinterop.RustBufferByReference>

internal fun RustBufferByReference.setValue(value: RustBufferByValue) {
    pointed.capacity = value.capacity
    pointed.len = value.len
    pointed.data = value.data?.reinterpret()
}
internal fun RustBufferByReference.getValue(): RustBufferByValue
    = pointed.reinterpret<perseverus_sdk.cinterop.RustBuffer>().readValue()


internal typealias ForeignBytes = CPointer<perseverus_sdk.cinterop.ForeignBytes>
internal var ForeignBytes.len: Int
    get() = pointed.len
    set(value) { pointed.len = value }
internal var ForeignBytes.data: Pointer?
    get() = pointed.data
    set(value) { pointed.data = value?.reinterpret() }

internal typealias ForeignBytesByValue = CValue<perseverus_sdk.cinterop.ForeignBytes>
internal val ForeignBytesByValue.len: Int
    get() = useContents { len }
internal val ForeignBytesByValue.data: Pointer?
    get() = useContents { data }

interface FfiConverter<KotlinType, FfiType> {
    // Convert an FFI type to a Kotlin type
    fun lift(value: FfiType): KotlinType

    // Convert an Kotlin type to an FFI type
    fun lower(value: KotlinType): FfiType

    // Read a Kotlin type from a `ByteBuffer`
    fun read(buf: ByteBuffer): KotlinType

    // Calculate bytes to allocate when creating a `RustBuffer`
    //
    // This must return at least as many bytes as the write() function will
    // write. It can return more bytes than needed, for example when writing
    // Strings we can't know the exact bytes needed until we the UTF-8
    // encoding, so we pessimistically allocate the largest size possible (3
    // bytes per codepoint).  Allocating extra bytes is not really a big deal
    // because the `RustBuffer` is short-lived.
    fun allocationSize(value: KotlinType): ULong

    // Write a Kotlin type to a `ByteBuffer`
    fun write(value: KotlinType, buf: ByteBuffer)

    // Lower a value into a `RustBuffer`
    //
    // This method lowers a value into a `RustBuffer` rather than the normal
    // FfiType.  It's used by the callback interface code.  Callback interface
    // returns are always serialized into a `RustBuffer` regardless of their
    // normal FFI type.
    fun lowerIntoRustBuffer(value: KotlinType): RustBufferByValue {
        val rbuf = RustBufferHelper.allocValue(allocationSize(value))
        val bbuf = rbuf.asByteBuffer()!!
        write(value, bbuf)
        return RustBufferByValue(
            capacity = rbuf.capacity,
            len = bbuf.position().toLong(),
            data = rbuf.data,
        )
    }

    // Lift a value from a `RustBuffer`.
    //
    // This here mostly because of the symmetry with `lowerIntoRustBuffer()`.
    // It's currently only used by the `FfiConverterRustBuffer` class below.
    fun liftFromRustBuffer(rbuf: RustBufferByValue): KotlinType {
        val byteBuf = rbuf.asByteBuffer()!!
        try {
           val item = read(byteBuf)
           if (byteBuf.hasRemaining()) {
               throw RuntimeException("junk remaining in buffer after lifting, something is very wrong!!")
           }
           return item
        } finally {
            RustBufferHelper.free(rbuf)
        }
    }
}

// FfiConverter that uses `RustBuffer` as the FfiType
interface FfiConverterRustBuffer<KotlinType>: FfiConverter<KotlinType, RustBufferByValue> {
    override fun lift(value: RustBufferByValue) = liftFromRustBuffer(value)
    override fun lower(value: KotlinType) = lowerIntoRustBuffer(value)
}

internal const val UNIFFI_CALL_SUCCESS = 0.toByte()
internal const val UNIFFI_CALL_ERROR = 1.toByte()
internal const val UNIFFI_CALL_UNEXPECTED_ERROR = 2.toByte()

// Default Implementations
internal fun UniffiRustCallStatus.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatus.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatus.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

internal fun UniffiRustCallStatusByValue.isSuccess(): Boolean
    = code == UNIFFI_CALL_SUCCESS

internal fun UniffiRustCallStatusByValue.isError(): Boolean
    = code == UNIFFI_CALL_ERROR

internal fun UniffiRustCallStatusByValue.isPanic(): Boolean
    = code == UNIFFI_CALL_UNEXPECTED_ERROR

// Each top-level error class has a companion object that can lift the error from the call status's rust buffer
interface UniffiRustCallStatusErrorHandler<E> {
    fun lift(errorBuf: RustBufferByValue): E;
}

// Helpers for calling Rust
// In practice we usually need to be synchronized to call this safely, so it doesn't
// synchronize itself

// Call a rust function that returns a Result<>.  Pass in the Error class companion that corresponds to the Err
internal inline fun <U, E: kotlin.Exception> uniffiRustCallWithError(errorHandler: UniffiRustCallStatusErrorHandler<E>, crossinline callback: (UniffiRustCallStatus) -> U): U {
    return UniffiRustCallStatusHelper.withReference() { status ->
        val returnValue = callback(status)
        uniffiCheckCallStatus(errorHandler, status)
        returnValue
    }
}

// Check `status` and throw an error if the call wasn't successful
internal fun<E: kotlin.Exception> uniffiCheckCallStatus(errorHandler: UniffiRustCallStatusErrorHandler<E>, status: UniffiRustCallStatus) {
    if (status.isSuccess()) {
        return
    } else if (status.isError()) {
        throw errorHandler.lift(status.errorBuf)
    } else if (status.isPanic()) {
        // when the rust code sees a panic, it tries to construct a rustbuffer
        // with the message.  but if that code panics, then it just sends back
        // an empty buffer.
        if (status.errorBuf.len > 0) {
            throw InternalException(FfiConverterString.lift(status.errorBuf))
        } else {
            throw InternalException("Rust panic")
        }
    } else {
        throw InternalException("Unknown rust call status: $status.code")
    }
}

// UniffiRustCallStatusErrorHandler implementation for times when we don't expect a CALL_ERROR
object UniffiNullRustCallStatusErrorHandler: UniffiRustCallStatusErrorHandler<InternalException> {
    override fun lift(errorBuf: RustBufferByValue): InternalException {
        RustBufferHelper.free(errorBuf)
        return InternalException("Unexpected CALL_ERROR")
    }
}

// Call a rust function that returns a plain value
internal inline fun <U> uniffiRustCall(crossinline callback: (UniffiRustCallStatus) -> U): U {
    return uniffiRustCallWithError(UniffiNullRustCallStatusErrorHandler, callback)
}

internal inline fun<T> uniffiTraitInterfaceCall(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
        callStatus.errorBuf = FfiConverterString.lower(e.toString())
    }
}

internal inline fun<T, reified E: Throwable> uniffiTraitInterfaceCallWithError(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
    lowerError: (E) -> RustBufferByValue
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Exception) {
        if (e is E) {
            callStatus.code = UNIFFI_CALL_ERROR
            callStatus.errorBuf = lowerError(e)
        } else {
            callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
            callStatus.errorBuf = FfiConverterString.lower(e.toString())
        }
    }
}

internal typealias UniffiRustCallStatus = CPointer<perseverus_sdk.cinterop.UniffiRustCallStatus>
internal var UniffiRustCallStatus.code: Byte
    get() = pointed.code
    set(value) { pointed.code = value }
internal var UniffiRustCallStatus.errorBuf: RustBufferByValue
    get() = pointed.errorBuf.readValue()
    set(value) { value.place(pointed.errorBuf.ptr) }

internal typealias UniffiRustCallStatusByValue = CValue<perseverus_sdk.cinterop.UniffiRustCallStatus>
fun UniffiRustCallStatusByValue(
    code: Byte,
    errorBuf: RustBufferByValue
): UniffiRustCallStatusByValue {
    return cValue<perseverus_sdk.cinterop.UniffiRustCallStatus> {
        this.code = code
        errorBuf.write(this.errorBuf.rawPtr)
    }
}
internal val UniffiRustCallStatusByValue.code: Byte
    get() = useContents { code }
internal val UniffiRustCallStatusByValue.errorBuf: RustBufferByValue
    get() = useContents { errorBuf.readValue() }

internal object UniffiRustCallStatusHelper {
    fun allocValue() = cValue<perseverus_sdk.cinterop.UniffiRustCallStatus>()
    fun <U> withReference(
        block: (UniffiRustCallStatus) -> U
    ): U {
        return memScoped {
            val status = alloc<perseverus_sdk.cinterop.UniffiRustCallStatus>()
            block(status.ptr)
        }
    }
}

internal class UniffiHandleMap<T: Any> {
    private val mapLock = kotlinx.atomicfu.locks.ReentrantLock()
    private val map = HashMap<Long, T>()

    // We'll start at 1L to prevent "Null Pointers" in native's `interpretCPointer`
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        syncAccess { map.put(handle, obj) }
        return handle
    }

    // Get an object from the handle map
    fun get(handle: Long): T {
        return syncAccess { map.get(handle) } ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    fun remove(handle: Long): T {
        return syncAccess { map.remove(handle) } ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }

    fun <T> syncAccess(block: () -> T): T {
        mapLock.lock()
        try {
            return block()
        } finally {
            mapLock.unlock()
        }
    }
}

typealias ByteByReference = CPointer<ByteVar>
fun ByteByReference.setValue(value: Byte) {
    this.pointed.value = value
}
fun ByteByReference.getValue() : Byte {
    return this.pointed.value
}

typealias DoubleByReference = CPointer<DoubleVar>
fun DoubleByReference.setValue(value: Double) {
    this.pointed.value = value
}
fun DoubleByReference.getValue() : Double {
    return this.pointed.value
}

typealias FloatByReference = CPointer<FloatVar>
fun FloatByReference.setValue(value: Float) {
    this.pointed.value = value
}
fun FloatByReference.getValue() : Float {
    return this.pointed.value
}

typealias IntByReference = CPointer<IntVar>
fun IntByReference.setValue(value: Int) {
    this.pointed.value = value
}
fun IntByReference.getValue() : Int {
    return this.pointed.value
}

typealias LongByReference = CPointer<LongVar>
fun LongByReference.setValue(value: Long) {
    this.pointed.value = value
}
fun LongByReference.getValue() : Long {
    return this.pointed.value
}

typealias PointerByReference = CPointer<COpaquePointerVar>
fun PointerByReference.setValue(value: Pointer?) {
    this.pointed.value = value
}
fun PointerByReference.getValue(): Pointer? {
    return this.pointed.value
}

typealias ShortByReference = CPointer<ShortVar>
fun ShortByReference.setValue(value: Short) {
    this.pointed.value = value
}
fun ShortByReference.getValue(): Short {
    return this.pointed.value
}

// Contains loading, initialization code,
// and the FFI Function declarations.

internal typealias UniffiRustFutureContinuationCallback = perseverus_sdk.cinterop.UniffiRustFutureContinuationCallback
internal typealias UniffiForeignFutureFree = perseverus_sdk.cinterop.UniffiForeignFutureFree
internal typealias UniffiCallbackInterfaceFree = perseverus_sdk.cinterop.UniffiCallbackInterfaceFree
internal typealias UniffiForeignFuture = CPointer<perseverus_sdk.cinterop.UniffiForeignFuture>

internal var UniffiForeignFuture.`handle`: Long
    get() = pointed.`handle`
    set(value) {
        pointed.`handle` = value
    }

internal var UniffiForeignFuture.`free`: UniffiForeignFutureFree?
    get() = pointed.`free`
    set(value) {
        pointed.`free` = value
    }


internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFuture) {
    `handle` = other.`handle`
    `free` = other.`free`
}
internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFutureUniffiByValue) {
    `handle` = other.`handle`
    `free` = other.`free`
}

internal typealias UniffiForeignFutureUniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFuture>
fun UniffiForeignFutureUniffiByValue(
    `handle`: Long,
    `free`: UniffiForeignFutureFree?,
): UniffiForeignFutureUniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFuture> {
        this.`handle` = `handle`
        this.`free` = `free`
    }
}


internal val UniffiForeignFutureUniffiByValue.`handle`: Long
    get() = useContents { `handle` }

internal val UniffiForeignFutureUniffiByValue.`free`: UniffiForeignFutureFree?
    get() = useContents { `free` }

internal typealias UniffiForeignFutureStructU8 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructU8>

internal var UniffiForeignFutureStructU8.`returnValue`: Byte
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU8.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU8UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU8>
fun UniffiForeignFutureStructU8UniffiByValue(
    `returnValue`: Byte,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU8UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU8> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU8UniffiByValue.`returnValue`: Byte
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU8UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU8 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteU8
internal typealias UniffiForeignFutureStructI8 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructI8>

internal var UniffiForeignFutureStructI8.`returnValue`: Byte
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI8.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI8UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI8>
fun UniffiForeignFutureStructI8UniffiByValue(
    `returnValue`: Byte,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI8UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI8> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI8UniffiByValue.`returnValue`: Byte
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI8UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI8 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteI8
internal typealias UniffiForeignFutureStructU16 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructU16>

internal var UniffiForeignFutureStructU16.`returnValue`: Short
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU16.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU16UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU16>
fun UniffiForeignFutureStructU16UniffiByValue(
    `returnValue`: Short,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU16UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU16> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU16UniffiByValue.`returnValue`: Short
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU16UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU16 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteU16
internal typealias UniffiForeignFutureStructI16 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructI16>

internal var UniffiForeignFutureStructI16.`returnValue`: Short
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI16.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI16UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI16>
fun UniffiForeignFutureStructI16UniffiByValue(
    `returnValue`: Short,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI16UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI16> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI16UniffiByValue.`returnValue`: Short
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI16UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI16 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteI16
internal typealias UniffiForeignFutureStructU32 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructU32>

internal var UniffiForeignFutureStructU32.`returnValue`: Int
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU32UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU32>
fun UniffiForeignFutureStructU32UniffiByValue(
    `returnValue`: Int,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU32UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU32UniffiByValue.`returnValue`: Int
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU32 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteU32
internal typealias UniffiForeignFutureStructI32 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructI32>

internal var UniffiForeignFutureStructI32.`returnValue`: Int
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI32UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI32>
fun UniffiForeignFutureStructI32UniffiByValue(
    `returnValue`: Int,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI32UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI32UniffiByValue.`returnValue`: Int
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI32 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteI32
internal typealias UniffiForeignFutureStructU64 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructU64>

internal var UniffiForeignFutureStructU64.`returnValue`: Long
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructU64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU64UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU64>
fun UniffiForeignFutureStructU64UniffiByValue(
    `returnValue`: Long,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructU64UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructU64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructU64UniffiByValue.`returnValue`: Long
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructU64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteU64 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteU64
internal typealias UniffiForeignFutureStructI64 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructI64>

internal var UniffiForeignFutureStructI64.`returnValue`: Long
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructI64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI64UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI64>
fun UniffiForeignFutureStructI64UniffiByValue(
    `returnValue`: Long,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructI64UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructI64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructI64UniffiByValue.`returnValue`: Long
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructI64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteI64 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteI64
internal typealias UniffiForeignFutureStructF32 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructF32>

internal var UniffiForeignFutureStructF32.`returnValue`: Float
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructF32.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF32UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructF32>
fun UniffiForeignFutureStructF32UniffiByValue(
    `returnValue`: Float,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructF32UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructF32> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructF32UniffiByValue.`returnValue`: Float
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructF32UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteF32 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteF32
internal typealias UniffiForeignFutureStructF64 = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructF64>

internal var UniffiForeignFutureStructF64.`returnValue`: Double
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructF64.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF64UniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructF64>
fun UniffiForeignFutureStructF64UniffiByValue(
    `returnValue`: Double,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructF64UniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructF64> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructF64UniffiByValue.`returnValue`: Double
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructF64UniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteF64 = perseverus_sdk.cinterop.UniffiForeignFutureCompleteF64
internal typealias UniffiForeignFutureStructPointer = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructPointer>

internal var UniffiForeignFutureStructPointer.`returnValue`: Pointer?
    get() = pointed.`returnValue`
    set(value) {
        pointed.`returnValue` = value
    }

internal var UniffiForeignFutureStructPointer.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointerUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructPointerUniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructPointer>
fun UniffiForeignFutureStructPointerUniffiByValue(
    `returnValue`: Pointer?,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructPointerUniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructPointer> {
        this.`returnValue` = `returnValue`
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructPointerUniffiByValue.`returnValue`: Pointer?
    get() = useContents { `returnValue` }

internal val UniffiForeignFutureStructPointerUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompletePointer = perseverus_sdk.cinterop.UniffiForeignFutureCompletePointer
internal typealias UniffiForeignFutureStructRustBuffer = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructRustBuffer>

internal var UniffiForeignFutureStructRustBuffer.`returnValue`: RustBufferByValue
    get() = pointed.`returnValue`.readValue()
    set(value) {
        value.write(pointed.`returnValue`.rawPtr)
    }

internal var UniffiForeignFutureStructRustBuffer.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBuffer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBufferUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructRustBufferUniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructRustBuffer>
fun UniffiForeignFutureStructRustBufferUniffiByValue(
    `returnValue`: RustBufferByValue,
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructRustBufferUniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructRustBuffer> {
        `returnValue`.write(this.`returnValue`.rawPtr)
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructRustBufferUniffiByValue.`returnValue`: RustBufferByValue
    get() = useContents { `returnValue`.readValue() }

internal val UniffiForeignFutureStructRustBufferUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteRustBuffer = perseverus_sdk.cinterop.UniffiForeignFutureCompleteRustBuffer
internal typealias UniffiForeignFutureStructVoid = CPointer<perseverus_sdk.cinterop.UniffiForeignFutureStructVoid>

internal var UniffiForeignFutureStructVoid.`callStatus`: UniffiRustCallStatusByValue
    get() = pointed.`callStatus`.readValue()
    set(value) {
        value.write(pointed.`callStatus`.rawPtr)
    }


internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoid) {
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoidUniffiByValue) {
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructVoidUniffiByValue = CValue<perseverus_sdk.cinterop.UniffiForeignFutureStructVoid>
fun UniffiForeignFutureStructVoidUniffiByValue(
    `callStatus`: UniffiRustCallStatusByValue,
): UniffiForeignFutureStructVoidUniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiForeignFutureStructVoid> {
        `callStatus`.write(this.`callStatus`.rawPtr)
    }
}


internal val UniffiForeignFutureStructVoidUniffiByValue.`callStatus`: UniffiRustCallStatusByValue
    get() = useContents { `callStatus`.readValue() }

internal typealias UniffiForeignFutureCompleteVoid = perseverus_sdk.cinterop.UniffiForeignFutureCompleteVoid
internal typealias UniffiCallbackInterfacePerseverusTransportMethod0 = perseverus_sdk.cinterop.UniffiCallbackInterfacePerseverusTransportMethod0
internal typealias UniffiVTableCallbackInterfacePerseverusTransport = CPointer<perseverus_sdk.cinterop.UniffiVTableCallbackInterfacePerseverusTransport>

internal var UniffiVTableCallbackInterfacePerseverusTransport.`send`: UniffiCallbackInterfacePerseverusTransportMethod0?
    get() = pointed.`send`
    set(value) {
        pointed.`send` = value
    }

internal var UniffiVTableCallbackInterfacePerseverusTransport.`uniffiFree`: UniffiCallbackInterfaceFree?
    get() = pointed.`uniffiFree`
    set(value) {
        pointed.`uniffiFree` = value
    }


internal fun UniffiVTableCallbackInterfacePerseverusTransport.uniffiSetValue(other: UniffiVTableCallbackInterfacePerseverusTransport) {
    `send` = other.`send`
    `uniffiFree` = other.`uniffiFree`
}
internal fun UniffiVTableCallbackInterfacePerseverusTransport.uniffiSetValue(other: UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue) {
    `send` = other.`send`
    `uniffiFree` = other.`uniffiFree`
}

internal typealias UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue = CValue<perseverus_sdk.cinterop.UniffiVTableCallbackInterfacePerseverusTransport>
fun UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue(
    `send`: UniffiCallbackInterfacePerseverusTransportMethod0?,
    `uniffiFree`: UniffiCallbackInterfaceFree?,
): UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue {
    return cValue<perseverus_sdk.cinterop.UniffiVTableCallbackInterfacePerseverusTransport> {
        this.`send` = `send`
        this.`uniffiFree` = `uniffiFree`
    }
}


internal val UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue.`send`: UniffiCallbackInterfacePerseverusTransportMethod0?
    get() = useContents { `send` }

internal val UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue.`uniffiFree`: UniffiCallbackInterfaceFree?
    get() = useContents { `uniffiFree` }
































































































internal interface UniffiLib {
    companion object {
        internal val INSTANCE: UniffiLib by lazy {
            UniffiLibInstance().also { lib ->
                uniffiCallbackInterfacePerseverusTransport.register(lib)
            }
        }
        
        // The Cleaner for the whole library
        internal val CLEANER: UniffiCleaner by lazy {
            UniffiCleaner.create()
        }
    }

    fun uniffi_perseverus_sdk_fn_clone_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    fun uniffi_perseverus_sdk_fn_free_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
        `config`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    fun uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
        `ptr`: Pointer?,
        `inputs`: RustBufferByValue,
        `options`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
        `ptr`: Pointer?,
        `method`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_current_month(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    fun uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
        `ptr`: Pointer?,
        `blob`: RustBufferByValue,
        `method`: RustBufferByValue,
        `spent`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_redeem(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    fun uniffi_perseverus_sdk_fn_clone_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    fun uniffi_perseverus_sdk_fn_free_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(
        `vtable`: UniffiVTableCallbackInterfacePerseverusTransport,
    ): Unit
    fun uniffi_perseverus_sdk_fn_method_perseverustransport_send(
        `ptr`: Pointer?,
        `request`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_func_check_transport(
        `endpoint`: RustBufferByValue,
        `transport`: Pointer?,
        `circuits`: Int,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    fun ffi_perseverus_sdk_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun ffi_perseverus_sdk_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun ffi_perseverus_sdk_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun ffi_perseverus_sdk_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun ffi_perseverus_sdk_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_u8(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    fun ffi_perseverus_sdk_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_i8(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    fun ffi_perseverus_sdk_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_u16(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    fun ffi_perseverus_sdk_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_i16(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    fun ffi_perseverus_sdk_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_u32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    fun ffi_perseverus_sdk_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_i32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    fun ffi_perseverus_sdk_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_u64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    fun ffi_perseverus_sdk_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_i64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    fun ffi_perseverus_sdk_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_f32(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float
    fun ffi_perseverus_sdk_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_f64(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double
    fun ffi_perseverus_sdk_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_pointer(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    fun ffi_perseverus_sdk_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    fun ffi_perseverus_sdk_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_cancel_void(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_free_void(
        `handle`: Long,
    ): Unit
    fun ffi_perseverus_sdk_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    fun uniffi_perseverus_sdk_checksum_func_check_transport(
    ): Short
    fun uniffi_perseverus_sdk_checksum_func_min_decoys_per_input(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_current_month(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_import_pack(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_list_packs(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_redeem(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverus_token_balance(
    ): Short
    fun uniffi_perseverus_sdk_checksum_method_perseverustransport_send(
    ): Short
    fun uniffi_perseverus_sdk_checksum_constructor_perseverus_connect(
    ): Short
    fun ffi_perseverus_sdk_uniffi_contract_version(
    ): Int
    
}

internal class UniffiLibInstance: UniffiLib {
    override fun uniffi_perseverus_sdk_fn_clone_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_clone_perseverus(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_free_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_free_perseverus(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
        `config`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
        `config`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
        `ptr`,
        `purchaseId`,
        `plan`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
        `ptr`: Pointer?,
        `inputs`: RustBufferByValue,
        `options`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
        `ptr`,
        `inputs`,
        `options`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
        `ptr`: Pointer?,
        `method`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
        `ptr`,
        `method`,
        `plan`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_current_month(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_current_month(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
        `ptr`: Pointer?,
        `blob`: RustBufferByValue,
        `method`: RustBufferByValue,
        `spent`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
        `ptr`,
        `blob`,
        `method`,
        `spent`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
        `ptr`,
        `purchaseId`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_redeem(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_redeem(
        `ptr`,
        `purchaseId`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_clone_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_clone_perseverustransport(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_free_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_free_perseverustransport(
        `ptr`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(
        `vtable`: UniffiVTableCallbackInterfacePerseverusTransport,
    ): Unit = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(
        `vtable`,
    )
    override fun uniffi_perseverus_sdk_fn_method_perseverustransport_send(
        `ptr`: Pointer?,
        `request`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_method_perseverustransport_send(
        `ptr`,
        `request`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_func_check_transport(
        `endpoint`: RustBufferByValue,
        `transport`: Pointer?,
        `circuits`: Int,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_func_check_transport(
        `endpoint`,
        `transport`,
        `circuits`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = perseverus_sdk.cinterop.uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.ffi_perseverus_sdk_rustbuffer_alloc(
        `size`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.ffi_perseverus_sdk_rustbuffer_from_bytes(
        `bytes`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rustbuffer_free(
        `buf`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.ffi_perseverus_sdk_rustbuffer_reserve(
        `buf`,
        `additional`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_u8(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_u8(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_u8(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_u8(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_u8(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_i8(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_i8(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_i8(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_i8(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_i8(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_u16(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_u16(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_u16(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_u16(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_u16(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_i16(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_i16(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_i16(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_i16(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_i16(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_u32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_u32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_u32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_u32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_u32(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_i32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_i32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_i32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_i32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_i32(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_u64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_u64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_u64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_u64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_u64(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_i64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_i64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_i64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_i64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_i64(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_f32(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_f32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_f32(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_f32(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_f32(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_f64(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_f64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_f64(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_f64(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_f64(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_pointer(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_pointer(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_pointer(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_pointer(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer? = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_pointer(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_rust_buffer(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_rust_buffer(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_rust_buffer(
        `handle`,
        uniffiCallStatus,
    )
    override fun ffi_perseverus_sdk_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_poll_void(
        `handle`,
        `callback`,
        `callbackData`,
    )
    override fun ffi_perseverus_sdk_rust_future_cancel_void(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_cancel_void(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_free_void(
        `handle`: Long,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_free_void(
        `handle`,
    )
    override fun ffi_perseverus_sdk_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit = perseverus_sdk.cinterop.ffi_perseverus_sdk_rust_future_complete_void(
        `handle`,
        uniffiCallStatus,
    )
    override fun uniffi_perseverus_sdk_checksum_func_check_transport(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_func_check_transport(
    )
    override fun uniffi_perseverus_sdk_checksum_func_min_decoys_per_input(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_func_min_decoys_per_input(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_current_month(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_current_month(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_import_pack(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_import_pack(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_list_packs(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_list_packs(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_redeem(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_redeem(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverus_token_balance(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverus_token_balance(
    )
    override fun uniffi_perseverus_sdk_checksum_method_perseverustransport_send(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_method_perseverustransport_send(
    )
    override fun uniffi_perseverus_sdk_checksum_constructor_perseverus_connect(
    ): Short = perseverus_sdk.cinterop.uniffi_perseverus_sdk_checksum_constructor_perseverus_connect(
    )
    override fun ffi_perseverus_sdk_uniffi_contract_version(
    ): Int = perseverus_sdk.cinterop.ffi_perseverus_sdk_uniffi_contract_version(
    )
    
}

// Public interface members begin here.



object FfiConverterUShort: FfiConverter<UShort, Short> {
    override fun lift(value: Short): UShort {
        return value.toUShort()
    }

    override fun read(buf: ByteBuffer): UShort {
        return lift(buf.getShort())
    }

    override fun lower(value: UShort): Short {
        return value.toShort()
    }

    override fun allocationSize(value: UShort) = 2UL

    override fun write(value: UShort, buf: ByteBuffer) {
        buf.putShort(value.toShort())
    }
}


object FfiConverterUInt: FfiConverter<UInt, Int> {
    override fun lift(value: Int): UInt {
        return value.toUInt()
    }

    override fun read(buf: ByteBuffer): UInt {
        return lift(buf.getInt())
    }

    override fun lower(value: UInt): Int {
        return value.toInt()
    }

    override fun allocationSize(value: UInt) = 4UL

    override fun write(value: UInt, buf: ByteBuffer) {
        buf.putInt(value.toInt())
    }
}


object FfiConverterULong: FfiConverter<ULong, Long> {
    override fun lift(value: Long): ULong {
        return value.toULong()
    }

    override fun read(buf: ByteBuffer): ULong {
        return lift(buf.getLong())
    }

    override fun lower(value: ULong): Long {
        return value.toLong()
    }

    override fun allocationSize(value: ULong) = 8UL

    override fun write(value: ULong, buf: ByteBuffer) {
        buf.putLong(value.toLong())
    }
}


object FfiConverterBoolean: FfiConverter<Boolean, Byte> {
    override fun lift(value: Byte): Boolean {
        return value.toInt() != 0
    }

    override fun read(buf: ByteBuffer): Boolean {
        return lift(buf.get())
    }

    override fun lower(value: Boolean): Byte {
        return if (value) 1.toByte() else 0.toByte()
    }

    override fun allocationSize(value: Boolean) = 1UL

    override fun write(value: Boolean, buf: ByteBuffer) {
        buf.put(lower(value))
    }
}




object FfiConverterString: FfiConverter<String, RustBufferByValue> {
    // Note: we don't inherit from FfiConverterRustBuffer, because we use a
    // special encoding when lowering/lifting.  We can use `RustBuffer.len` to
    // store our length and avoid writing it out to the buffer.
    override fun lift(value: RustBufferByValue): String {
        try {
            require(value.len <= Int.MAX_VALUE) {
        val length = value.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
            val byteArr =  value.asByteBuffer()!!.get(value.len.toInt())
            return byteArr.decodeToString()
        } finally {
            RustBufferHelper.free(value)
        }
    }

    override fun read(buf: ByteBuffer): String {
        val len = buf.getInt()
        val byteArr = buf.get(len)
        return byteArr.decodeToString()
    }

    override fun lower(value: String): RustBufferByValue {
        return RustBufferHelper.allocValue(value.utf8Size().toULong()).apply {
            asByteBuffer()!!.writeUtf8(value)
        }
    }

    // We aren't sure exactly how many bytes our string will be once it's UTF-8
    // encoded.  Allocate 3 bytes per UTF-16 code unit which will always be
    // enough.
    override fun allocationSize(value: String): ULong {
        val sizeForLength = 4UL
        val sizeForString = value.length.toULong() * 3UL
        return sizeForLength + sizeForString
    }

    override fun write(value: String, buf: ByteBuffer) {
        buf.putInt(value.utf8Size().toInt())
        buf.writeUtf8(value)
    }
}


object FfiConverterByteArray: FfiConverterRustBuffer<ByteArray> {
    override fun read(buf: ByteBuffer): ByteArray {
        val len = buf.getInt()
        val byteArr = buf.get(len)
        return byteArr
    }
    override fun allocationSize(value: ByteArray): ULong {
        return 4UL + value.size.toULong()
    }
    override fun write(value: ByteArray, buf: ByteBuffer) {
        buf.putInt(value.size)
        buf.put(value)
    }
}



actual open class Perseverus: Disposable, PerseverusInterface {

    constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_free_perseverus(ptr, status)
                }
            }
        }
    }

    fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_clone_perseverus(pointer!!, status)
        }!!
    }

    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    actual override fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan) {
        callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    FfiConverterTypePlan.lower(`plan`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Analyse the inputs of a transaction before broadcast.
     *
     * Coins already graded on this device are answered locally, with no
     * request and no token spent (`token_spent` is false on those reports).
     * Spends one token per distinct funding transaction that is found in the
     * filters. Inputs that are ungraded (excluded by skip rules) or not
     * covered (no filter yet) cost nothing. Fails with `InsufficientTokens`
     * before spending anything if the balance is too low.
     */
    @Throws(PerseverusException::class)
    actual override fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult {
        return FfiConverterTypeAnalysisResult.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
                    it,
                    FfiConverterSequenceTypeInputRef.lower(`inputs`),
                    FfiConverterTypeAnalyzeOptions.lower(`options`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    actual override fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase {
        return FfiConverterTypePurchase.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
                    it,
                    FfiConverterTypePayMethod.lower(`method`),
                    FfiConverterTypePlan.lower(`plan`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    actual override fun `currentMonth`(): kotlin.UInt {
        return FfiConverterUInt.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_current_month(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    actual override fun `forgetCachedGrades`() {
        callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
                    it,
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    actual override fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo {
        return FfiConverterTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
                    it,
                    FfiConverterByteArray.lower(`blob`),
                    FfiConverterString.lower(`method`),
                    FfiConverterOptionalSequenceBoolean.lower(`spent`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    @Throws(PerseverusException::class)
    actual override fun `listPacks`(): List<PackInfo> {
        return FfiConverterSequenceTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    actual override fun `pendingPurchases`(): List<kotlin.String> {
        return FfiConverterSequenceString.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    actual override fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState {
        return FfiConverterTypePurchaseState.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    actual override fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo> {
        return FfiConverterSequenceTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_redeem(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    actual override fun `serverPubkey`(): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Unspent tokens in currently active packs. Local; no network call
     * except fetching the current month.
     */
    @Throws(PerseverusException::class)
    actual override fun `tokenBalance`(): kotlin.UInt {
        return FfiConverterUInt.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }


    
    actual companion object {
        
        /**
         * Configure transport, open local storage and fetch (and optionally pin)
         * the server's OPRF public key.
         */
        @Throws(PerseverusException::class)
        actual fun `connect`(`config`: Config): Perseverus {
            return FfiConverterTypePerseverus.lift(uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
                    FfiConverterTypeConfig.lower(`config`),
                    uniffiRustCallStatus,
                )
            }!!)
        }

        
    }
    
}





object FfiConverterTypePerseverus: FfiConverter<Perseverus, Pointer> {

    override fun lower(value: Perseverus): Pointer {
        return value.uniffiClonePointer()
    }

    override fun lift(value: Pointer): Perseverus {
        return Perseverus(value)
    }

    override fun read(buf: ByteBuffer): Perseverus {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: Perseverus) = 8UL

    override fun write(value: Perseverus, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}
    
// The cleaner interface for Object finalization code to run.
// This is the entry point to any implementation that we're using.
//
// The cleaner registers disposables and returns cleanables, so now we are
// defining a `UniffiCleaner` with a `UniffiClenaer.Cleanable` to abstract the
// different implementations available at compile time.
interface UniffiCleaner {
    interface Cleanable {
        fun clean()
    }

    fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable

    companion object
}

private class NativeCleaner : UniffiCleaner {
    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        // Ignore value here. In Kotlin/Native, if a cleaner object is referenced by the resource
        // object, both objects might leak and cleanupAction won't be called.
        //
        // Since this cleanable instance will be referenced by the resource instance, ignoring
        // the resource and making the cleaner only reference the disposable prevents the cleaner
        // from making a reference cycle thus able to destroy the disposable at a proper moment.
        UniffiNativeCleanable(disposable)
}

private class UniffiNativeCleanable(val disposable: Disposable) : UniffiCleaner.Cleanable {
    private val cleanAction = UniffiNativeCleanAction(disposable)

    @Suppress("unused")
    @OptIn(ExperimentalNativeApi::class)
    private val cleaner = createCleaner(cleanAction, UniffiNativeCleanAction::clean)

    override fun clean() {
        cleanAction.clean()
    }

    private class UniffiNativeCleanAction(private val disposable: Disposable) {
        private val cleaned = atomic(false)
        fun clean() {
            if (cleaned.compareAndSet(false, true)) {
                disposable.destroy()
            }
        }
    }
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner =
    NativeCleaner()



/**
 * A wallet-provided way to send the SDK's HTTP requests, e.g. over the
 * wallet's own Tor client. Implement it in Kotlin or Swift and pass it as
 * `Transport.Custom`.
 *
 * Rules:
 * * Route every request through Tor. Never fall back to a direct
 * connection: that would show the server the user's IP address.
 * * Requests with different `circuit` tags must use different Tor
 * circuits (different exit relays). Requests with the same tag may
 * share one.
 * * Return the response for any HTTP status; throw `TransportError` only
 * when there is no response.
 *
 * `send` is called on the thread that called the SDK method (the SDK is
 * blocking), so it may block: in Kotlin, `runBlocking { … }` inside `send`
 * is fine. The SDK may call it from several threads at once.
 */
actual open class PerseverusTransportImpl: Disposable, PerseverusTransport {

    constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    actual constructor(noPointer: NoPointer) {
        this.pointer = null
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(null))
    }

    protected val pointer: Pointer?
    protected val cleanable: UniffiCleaner.Cleanable

    private val wasDestroyed: kotlinx.atomicfu.AtomicBoolean = kotlinx.atomicfu.atomic(false)
    private val callCounter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    private val lock = kotlinx.atomicfu.locks.ReentrantLock()

    private fun <T> synchronized(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    actual override fun destroy() {
        // Only allow a single call to this method.
        // TODO: maybe we should log a warning if called more than once?
        if (this.wasDestroyed.compareAndSet(false, true)) {
            // This decrement always matches the initial count of 1 given at creation time.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    actual override fun close() {
        synchronized { this.destroy() }
    }

    internal inline fun <R> callWithPointer(block: (ptr: Pointer) -> R): R {
        // Check and increment the call counter, to keep the object alive.
        // This needs a compare-and-set retry loop in case of concurrent updates.
        do {
            val c = this.callCounter.value
            if (c == 0L) {
                throw IllegalStateException("${this::class::simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this::class::simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        // Now we can safely do the method call without the pointer being freed concurrently.
        try {
            return block(this.uniffiClonePointer())
        } finally {
            // This decrement always matches the increment we performed above.
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable.clean()
            }
        }
    }

    // Use a static inner class instead of a closure so as not to accidentally
    // capture `this` as part of the cleanable's action.
    private class UniffiPointerDestroyer(private val pointer: Pointer?) : Disposable {
        override fun destroy() {
            pointer?.let { ptr ->
                uniffiRustCall { status ->
                    UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_free_perseverustransport(ptr, status)
                }
            }
        }
    }

    fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_clone_perseverustransport(pointer!!, status)
        }!!
    }

    
    @Throws(TransportException::class)
    actual override fun `send`(`request`: TransportRequest): TransportResponse {
        return FfiConverterTypeTransportResponse.lift(callWithPointer {
            uniffiRustCallWithError(TransportExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_method_perseverustransport_send(
                    it,
                    FfiConverterTypeTransportRequest.lower(`request`),
                    uniffiRustCallStatus,
                )
            }
        })
    }


    
    
    actual companion object
    
}





object FfiConverterTypePerseverusTransport: FfiConverter<PerseverusTransport, Pointer> {
    internal val handleMap = UniffiHandleMap<PerseverusTransport>()

    override fun lower(value: PerseverusTransport): Pointer {
        return handleMap.insert(value).toPointer()
    }

    override fun lift(value: Pointer): PerseverusTransport {
        return PerseverusTransportImpl(value)
    }

    override fun read(buf: ByteBuffer): PerseverusTransport {
        // The Rust code always writes pointers as 8 bytes, and will
        // fail to compile if they don't fit.
        return lift(buf.getLong().toPointer())
    }

    override fun allocationSize(value: PerseverusTransport) = 8UL

    override fun write(value: PerseverusTransport, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
}

internal const val IDX_CALLBACK_FREE = 0
// Callback return codes
internal const val UNIFFI_CALLBACK_SUCCESS = 0
internal const val UNIFFI_CALLBACK_ERROR = 1
internal const val UNIFFI_CALLBACK_UNEXPECTED_ERROR = 2

abstract class FfiConverterCallbackInterface<CallbackInterface: Any>: FfiConverter<CallbackInterface, Long> {
    internal val handleMap = UniffiHandleMap<CallbackInterface>()

    internal fun drop(handle: Long) {
        handleMap.remove(handle)
    }

    override fun lift(value: Long): CallbackInterface {
        return handleMap.get(value)
    }

    override fun read(buf: ByteBuffer) = lift(buf.getLong())

    override fun lower(value: CallbackInterface) = handleMap.insert(value)

    override fun allocationSize(value: CallbackInterface) = 8UL

    override fun write(value: CallbackInterface, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}


// Put the implementation in an object so we don't pollute the top-level namespace
internal object uniffiCallbackInterfacePerseverusTransport {
    internal fun `send`(
        `uniffiHandle`: Long,
        `request`: RustBufferByValue,
        `uniffiOutReturn`: RustBuffer,
        uniffiCallStatus: UniffiRustCallStatus,
    ) {
        val uniffiObj = FfiConverterTypePerseverusTransport.handleMap.get(uniffiHandle)
        val makeCall = { ->
            uniffiObj.`send`(
                FfiConverterTypeTransportRequest.lift(`request`),
            )
        }
        val writeReturn = { uniffiResultValue: TransportResponse ->
            uniffiOutReturn.setValue(FfiConverterTypeTransportResponse.lower(uniffiResultValue))
        }
        uniffiTraitInterfaceCallWithError(
            uniffiCallStatus,
            makeCall,
            writeReturn,
        ) { e: TransportException -> FfiConverterTypeTransportError.lower(e) }
    }
    
    internal fun uniffiFree(handle: Long) {
        FfiConverterTypePerseverusTransport.handleMap.remove(handle)
    }

    internal val vtable = nativeHeap.alloc<perseverus_sdk.cinterop.UniffiVTableCallbackInterfacePerseverusTransport> {
        @Suppress("UNCHECKED_CAST")
        this.`send` = staticCFunction {
            `uniffiHandle`: Long,
            `request`: RustBufferByValue,
            `uniffiOutReturn`: RustBuffer,
            uniffiCallStatus: UniffiRustCallStatus,
            ->
            uniffiCallbackInterfacePerseverusTransport.`send`(
                `uniffiHandle`,
                `request`,
                `uniffiOutReturn`,
                uniffiCallStatus,
            )
        } as perseverus_sdk.cinterop.UniffiCallbackInterfacePerseverusTransportMethod0
        this.uniffiFree = staticCFunction { handle: Long ->
            uniffiCallbackInterfacePerseverusTransport.uniffiFree(handle)
        }
    }.ptr

    internal fun register(lib: UniffiLib) {
        lib.uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(vtable)
    }
}




object FfiConverterTypeAnalysisResult: FfiConverterRustBuffer<AnalysisResult> {
    override fun read(buf: ByteBuffer): AnalysisResult {
        return AnalysisResult(
            FfiConverterSequenceTypePrivacyReport.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterULong.read(buf),
        )
    }

    override fun allocationSize(value: AnalysisResult) = (
            FfiConverterSequenceTypePrivacyReport.allocationSize(value.`reports`) +
            FfiConverterUInt.allocationSize(value.`tokensSpent`) +
            FfiConverterUInt.allocationSize(value.`filtersDownloaded`) +
            FfiConverterULong.allocationSize(value.`bytesDownloaded`)
    )

    override fun write(value: AnalysisResult, buf: ByteBuffer) {
        FfiConverterSequenceTypePrivacyReport.write(value.`reports`, buf)
        FfiConverterUInt.write(value.`tokensSpent`, buf)
        FfiConverterUInt.write(value.`filtersDownloaded`, buf)
        FfiConverterULong.write(value.`bytesDownloaded`, buf)
    }
}




object FfiConverterTypeAnalyzeOptions: FfiConverterRustBuffer<AnalyzeOptions> {
    override fun read(buf: ByteBuffer): AnalyzeOptions {
        return AnalyzeOptions(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: AnalyzeOptions) = (
            FfiConverterUInt.allocationSize(value.`decoysPerInput`) +
            FfiConverterUInt.allocationSize(value.`chainTip`)
    )

    override fun write(value: AnalyzeOptions, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`decoysPerInput`, buf)
        FfiConverterUInt.write(value.`chainTip`, buf)
    }
}




object FfiConverterTypeCircuitExits: FfiConverterRustBuffer<CircuitExits> {
    override fun read(buf: ByteBuffer): CircuitExits {
        return CircuitExits(
            FfiConverterString.read(buf),
            FfiConverterSequenceString.read(buf),
        )
    }

    override fun allocationSize(value: CircuitExits) = (
            FfiConverterString.allocationSize(value.`circuit`) +
            FfiConverterSequenceString.allocationSize(value.`exits`)
    )

    override fun write(value: CircuitExits, buf: ByteBuffer) {
        FfiConverterString.write(value.`circuit`, buf)
        FfiConverterSequenceString.write(value.`exits`, buf)
    }
}




object FfiConverterTypeConfig: FfiConverterRustBuffer<Config> {
    override fun read(buf: ByteBuffer): Config {
        return Config(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeTransport.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: Config) = (
            FfiConverterString.allocationSize(value.`endpoint`) +
            FfiConverterString.allocationSize(value.`dataDir`) +
            FfiConverterTypeTransport.allocationSize(value.`transport`) +
            FfiConverterOptionalString.allocationSize(value.`expectedServerPubkey`) +
            FfiConverterOptionalString.allocationSize(value.`provingKeyPath`)
    )

    override fun write(value: Config, buf: ByteBuffer) {
        FfiConverterString.write(value.`endpoint`, buf)
        FfiConverterString.write(value.`dataDir`, buf)
        FfiConverterTypeTransport.write(value.`transport`, buf)
        FfiConverterOptionalString.write(value.`expectedServerPubkey`, buf)
        FfiConverterOptionalString.write(value.`provingKeyPath`, buf)
    }
}




object FfiConverterTypeFinding: FfiConverterRustBuffer<Finding> {
    override fun read(buf: ByteBuffer): Finding {
        return Finding(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeSeverity.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: Finding) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`title`) +
            FfiConverterTypeSeverity.allocationSize(value.`severity`) +
            FfiConverterString.allocationSize(value.`confidence`) +
            FfiConverterString.allocationSize(value.`description`) +
            FfiConverterString.allocationSize(value.`recommendation`)
    )

    override fun write(value: Finding, buf: ByteBuffer) {
        FfiConverterString.write(value.`id`, buf)
        FfiConverterString.write(value.`title`, buf)
        FfiConverterTypeSeverity.write(value.`severity`, buf)
        FfiConverterString.write(value.`confidence`, buf)
        FfiConverterString.write(value.`description`, buf)
        FfiConverterString.write(value.`recommendation`, buf)
    }
}




object FfiConverterTypeHeader: FfiConverterRustBuffer<Header> {
    override fun read(buf: ByteBuffer): Header {
        return Header(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: Header) = (
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterString.allocationSize(value.`value`)
    )

    override fun write(value: Header, buf: ByteBuffer) {
        FfiConverterString.write(value.`name`, buf)
        FfiConverterString.write(value.`value`, buf)
    }
}




object FfiConverterTypeInputRef: FfiConverterRustBuffer<InputRef> {
    override fun read(buf: ByteBuffer): InputRef {
        return InputRef(
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalULong.read(buf),
        )
    }

    override fun allocationSize(value: InputRef) = (
            FfiConverterString.allocationSize(value.`txid`) +
            FfiConverterUInt.allocationSize(value.`vout`) +
            FfiConverterUInt.allocationSize(value.`blockHeight`) +
            FfiConverterOptionalULong.allocationSize(value.`valueSats`)
    )

    override fun write(value: InputRef, buf: ByteBuffer) {
        FfiConverterString.write(value.`txid`, buf)
        FfiConverterUInt.write(value.`vout`, buf)
        FfiConverterUInt.write(value.`blockHeight`, buf)
        FfiConverterOptionalULong.write(value.`valueSats`, buf)
    }
}




object FfiConverterTypePackInfo: FfiConverterRustBuffer<PackInfo> {
    override fun read(buf: ByteBuffer): PackInfo {
        return PackInfo(
            FfiConverterULong.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterString.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: PackInfo) = (
            FfiConverterULong.allocationSize(value.`packId`) +
            FfiConverterUInt.allocationSize(value.`size`) +
            FfiConverterUInt.allocationSize(value.`remaining`) +
            FfiConverterUInt.allocationSize(value.`startMonth`) +
            FfiConverterUInt.allocationSize(value.`expirationMonth`) +
            FfiConverterString.allocationSize(value.`method`) +
            FfiConverterULong.allocationSize(value.`acquiredAt`) +
            FfiConverterBoolean.allocationSize(value.`active`) +
            FfiConverterBoolean.allocationSize(value.`revoked`)
    )

    override fun write(value: PackInfo, buf: ByteBuffer) {
        FfiConverterULong.write(value.`packId`, buf)
        FfiConverterUInt.write(value.`size`, buf)
        FfiConverterUInt.write(value.`remaining`, buf)
        FfiConverterUInt.write(value.`startMonth`, buf)
        FfiConverterUInt.write(value.`expirationMonth`, buf)
        FfiConverterString.write(value.`method`, buf)
        FfiConverterULong.write(value.`acquiredAt`, buf)
        FfiConverterBoolean.write(value.`active`, buf)
        FfiConverterBoolean.write(value.`revoked`, buf)
    }
}




object FfiConverterTypePrivacyReport: FfiConverterRustBuffer<PrivacyReport> {
    override fun read(buf: ByteBuffer): PrivacyReport {
        return PrivacyReport(
            FfiConverterUInt.read(buf),
            FfiConverterTypeReportStatus.read(buf),
            FfiConverterTypeInputRef.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalUInt.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalTypeRecommendation.read(buf),
            FfiConverterSequenceTypeFinding.read(buf),
            FfiConverterTypeSeverityCounts.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterOptionalTypeReportError.read(buf),
        )
    }

    override fun allocationSize(value: PrivacyReport) = (
            FfiConverterUInt.allocationSize(value.`schemaVersion`) +
            FfiConverterTypeReportStatus.allocationSize(value.`status`) +
            FfiConverterTypeInputRef.allocationSize(value.`input`) +
            FfiConverterOptionalString.allocationSize(value.`grade`) +
            FfiConverterOptionalString.allocationSize(value.`gradeBand`) +
            FfiConverterOptionalUInt.allocationSize(value.`score`) +
            FfiConverterBoolean.allocationSize(value.`scoreIsExact`) +
            FfiConverterString.allocationSize(value.`profile`) +
            FfiConverterOptionalTypeRecommendation.allocationSize(value.`primaryRecommendation`) +
            FfiConverterSequenceTypeFinding.allocationSize(value.`findings`) +
            FfiConverterTypeSeverityCounts.allocationSize(value.`severityCounts`) +
            FfiConverterBoolean.allocationSize(value.`includeInWalletAverage`) +
            FfiConverterOptionalString.allocationSize(value.`rawTag`) +
            FfiConverterBoolean.allocationSize(value.`tokenSpent`) +
            FfiConverterOptionalTypeReportError.allocationSize(value.`error`)
    )

    override fun write(value: PrivacyReport, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`schemaVersion`, buf)
        FfiConverterTypeReportStatus.write(value.`status`, buf)
        FfiConverterTypeInputRef.write(value.`input`, buf)
        FfiConverterOptionalString.write(value.`grade`, buf)
        FfiConverterOptionalString.write(value.`gradeBand`, buf)
        FfiConverterOptionalUInt.write(value.`score`, buf)
        FfiConverterBoolean.write(value.`scoreIsExact`, buf)
        FfiConverterString.write(value.`profile`, buf)
        FfiConverterOptionalTypeRecommendation.write(value.`primaryRecommendation`, buf)
        FfiConverterSequenceTypeFinding.write(value.`findings`, buf)
        FfiConverterTypeSeverityCounts.write(value.`severityCounts`, buf)
        FfiConverterBoolean.write(value.`includeInWalletAverage`, buf)
        FfiConverterOptionalString.write(value.`rawTag`, buf)
        FfiConverterBoolean.write(value.`tokenSpent`, buf)
        FfiConverterOptionalTypeReportError.write(value.`error`, buf)
    }
}




object FfiConverterTypePurchase: FfiConverterRustBuffer<Purchase> {
    override fun read(buf: ByteBuffer): Purchase {
        return Purchase(
            FfiConverterString.read(buf),
            FfiConverterTypePayMethod.read(buf),
            FfiConverterTypePlan.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalULong.read(buf),
            FfiConverterOptionalULong.read(buf),
        )
    }

    override fun allocationSize(value: Purchase) = (
            FfiConverterString.allocationSize(value.`purchaseId`) +
            FfiConverterTypePayMethod.allocationSize(value.`method`) +
            FfiConverterTypePlan.allocationSize(value.`plan`) +
            FfiConverterUInt.allocationSize(value.`packs`) +
            FfiConverterUInt.allocationSize(value.`tokens`) +
            FfiConverterString.allocationSize(value.`paymentRequest`) +
            FfiConverterOptionalULong.allocationSize(value.`amountSat`) +
            FfiConverterOptionalULong.allocationSize(value.`expiresAt`)
    )

    override fun write(value: Purchase, buf: ByteBuffer) {
        FfiConverterString.write(value.`purchaseId`, buf)
        FfiConverterTypePayMethod.write(value.`method`, buf)
        FfiConverterTypePlan.write(value.`plan`, buf)
        FfiConverterUInt.write(value.`packs`, buf)
        FfiConverterUInt.write(value.`tokens`, buf)
        FfiConverterString.write(value.`paymentRequest`, buf)
        FfiConverterOptionalULong.write(value.`amountSat`, buf)
        FfiConverterOptionalULong.write(value.`expiresAt`, buf)
    }
}




object FfiConverterTypeRecommendation: FfiConverterRustBuffer<Recommendation> {
    override fun read(buf: ByteBuffer): Recommendation {
        return Recommendation(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: Recommendation) = (
            FfiConverterString.allocationSize(value.`urgency`) +
            FfiConverterString.allocationSize(value.`headline`) +
            FfiConverterString.allocationSize(value.`detail`)
    )

    override fun write(value: Recommendation, buf: ByteBuffer) {
        FfiConverterString.write(value.`urgency`, buf)
        FfiConverterString.write(value.`headline`, buf)
        FfiConverterString.write(value.`detail`, buf)
    }
}




object FfiConverterTypeReportError: FfiConverterRustBuffer<ReportError> {
    override fun read(buf: ByteBuffer): ReportError {
        return ReportError(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: ReportError) = (
            FfiConverterString.allocationSize(value.`code`) +
            FfiConverterString.allocationSize(value.`message`) +
            FfiConverterBoolean.allocationSize(value.`retryable`)
    )

    override fun write(value: ReportError, buf: ByteBuffer) {
        FfiConverterString.write(value.`code`, buf)
        FfiConverterString.write(value.`message`, buf)
        FfiConverterBoolean.write(value.`retryable`, buf)
    }
}




object FfiConverterTypeSeverityCounts: FfiConverterRustBuffer<SeverityCounts> {
    override fun read(buf: ByteBuffer): SeverityCounts {
        return SeverityCounts(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: SeverityCounts) = (
            FfiConverterUInt.allocationSize(value.`critical`) +
            FfiConverterUInt.allocationSize(value.`high`) +
            FfiConverterUInt.allocationSize(value.`medium`) +
            FfiConverterUInt.allocationSize(value.`low`) +
            FfiConverterUInt.allocationSize(value.`info`) +
            FfiConverterUInt.allocationSize(value.`good`)
    )

    override fun write(value: SeverityCounts, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`critical`, buf)
        FfiConverterUInt.write(value.`high`, buf)
        FfiConverterUInt.write(value.`medium`, buf)
        FfiConverterUInt.write(value.`low`, buf)
        FfiConverterUInt.write(value.`info`, buf)
        FfiConverterUInt.write(value.`good`, buf)
    }
}




object FfiConverterTypeTransportCheck: FfiConverterRustBuffer<TransportCheck> {
    override fun read(buf: ByteBuffer): TransportCheck {
        return TransportCheck(
            FfiConverterTypeTransportVerdict.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterSequenceTypeCircuitExits.read(buf),
        )
    }

    override fun allocationSize(value: TransportCheck) = (
            FfiConverterTypeTransportVerdict.allocationSize(value.`verdict`) +
            FfiConverterString.allocationSize(value.`summary`) +
            FfiConverterUInt.allocationSize(value.`circuitsTested`) +
            FfiConverterUInt.allocationSize(value.`distinctExits`) +
            FfiConverterUInt.allocationSize(value.`sharedExits`) +
            FfiConverterUInt.allocationSize(value.`refusedRequests`) +
            FfiConverterUInt.allocationSize(value.`circuitsThatChangedExit`) +
            FfiConverterSequenceTypeCircuitExits.allocationSize(value.`results`)
    )

    override fun write(value: TransportCheck, buf: ByteBuffer) {
        FfiConverterTypeTransportVerdict.write(value.`verdict`, buf)
        FfiConverterString.write(value.`summary`, buf)
        FfiConverterUInt.write(value.`circuitsTested`, buf)
        FfiConverterUInt.write(value.`distinctExits`, buf)
        FfiConverterUInt.write(value.`sharedExits`, buf)
        FfiConverterUInt.write(value.`refusedRequests`, buf)
        FfiConverterUInt.write(value.`circuitsThatChangedExit`, buf)
        FfiConverterSequenceTypeCircuitExits.write(value.`results`, buf)
    }
}




object FfiConverterTypeTransportRequest: FfiConverterRustBuffer<TransportRequest> {
    override fun read(buf: ByteBuffer): TransportRequest {
        return TransportRequest(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterSequenceTypeHeader.read(buf),
            FfiConverterByteArray.read(buf),
            FfiConverterString.read(buf),
            FfiConverterULong.read(buf),
        )
    }

    override fun allocationSize(value: TransportRequest) = (
            FfiConverterString.allocationSize(value.`method`) +
            FfiConverterString.allocationSize(value.`url`) +
            FfiConverterSequenceTypeHeader.allocationSize(value.`headers`) +
            FfiConverterByteArray.allocationSize(value.`body`) +
            FfiConverterString.allocationSize(value.`circuit`) +
            FfiConverterULong.allocationSize(value.`timeoutMs`)
    )

    override fun write(value: TransportRequest, buf: ByteBuffer) {
        FfiConverterString.write(value.`method`, buf)
        FfiConverterString.write(value.`url`, buf)
        FfiConverterSequenceTypeHeader.write(value.`headers`, buf)
        FfiConverterByteArray.write(value.`body`, buf)
        FfiConverterString.write(value.`circuit`, buf)
        FfiConverterULong.write(value.`timeoutMs`, buf)
    }
}




object FfiConverterTypeTransportResponse: FfiConverterRustBuffer<TransportResponse> {
    override fun read(buf: ByteBuffer): TransportResponse {
        return TransportResponse(
            FfiConverterUShort.read(buf),
            FfiConverterSequenceTypeHeader.read(buf),
            FfiConverterByteArray.read(buf),
        )
    }

    override fun allocationSize(value: TransportResponse) = (
            FfiConverterUShort.allocationSize(value.`status`) +
            FfiConverterSequenceTypeHeader.allocationSize(value.`headers`) +
            FfiConverterByteArray.allocationSize(value.`body`)
    )

    override fun write(value: TransportResponse, buf: ByteBuffer) {
        FfiConverterUShort.write(value.`status`, buf)
        FfiConverterSequenceTypeHeader.write(value.`headers`, buf)
        FfiConverterByteArray.write(value.`body`, buf)
    }
}





object FfiConverterTypePayMethod: FfiConverterRustBuffer<PayMethod> {
    override fun read(buf: ByteBuffer) = try {
        PayMethod.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PayMethod) = 4UL

    override fun write(value: PayMethod, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




object PerseverusExceptionErrorHandler : UniffiRustCallStatusErrorHandler<PerseverusException> {
    override fun lift(errorBuf: RustBufferByValue): PerseverusException = FfiConverterTypePerseverusError.lift(errorBuf)
}

object FfiConverterTypePerseverusError : FfiConverterRustBuffer<PerseverusException> {
    override fun read(buf: ByteBuffer): PerseverusException {
        return when (buf.getInt()) {
            1 -> PerseverusException.Network(
                FfiConverterString.read(buf),
                )
            2 -> PerseverusException.Server(
                FfiConverterUShort.read(buf),
                FfiConverterString.read(buf),
                )
            3 -> PerseverusException.Verification(
                FfiConverterString.read(buf),
                )
            4 -> PerseverusException.InsufficientTokens(
                FfiConverterUInt.read(buf),
                FfiConverterUInt.read(buf),
                )
            5 -> PerseverusException.NotPaid()
            6 -> PerseverusException.InvalidArgument(
                FfiConverterString.read(buf),
                )
            7 -> PerseverusException.Unsupported(
                FfiConverterString.read(buf),
                )
            8 -> PerseverusException.Storage(
                FfiConverterString.read(buf),
                )
            9 -> PerseverusException.Internal(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: PerseverusException): ULong {
        return when (value) {
            is PerseverusException.Network -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.Server -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterUShort.allocationSize(value.`status`)
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.Verification -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.InsufficientTokens -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterUInt.allocationSize(value.`needed`)
                + FfiConverterUInt.allocationSize(value.`available`)
            )
            is PerseverusException.NotPaid -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
            )
            is PerseverusException.InvalidArgument -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.Unsupported -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.Storage -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is PerseverusException.Internal -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: PerseverusException, buf: ByteBuffer) {
        when (value) {
            is PerseverusException.Network -> {
                buf.putInt(1)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.Server -> {
                buf.putInt(2)
                FfiConverterUShort.write(value.`status`, buf)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.Verification -> {
                buf.putInt(3)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.InsufficientTokens -> {
                buf.putInt(4)
                FfiConverterUInt.write(value.`needed`, buf)
                FfiConverterUInt.write(value.`available`, buf)
                Unit
            }
            is PerseverusException.NotPaid -> {
                buf.putInt(5)
                Unit
            }
            is PerseverusException.InvalidArgument -> {
                buf.putInt(6)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.Unsupported -> {
                buf.putInt(7)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.Storage -> {
                buf.putInt(8)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is PerseverusException.Internal -> {
                buf.putInt(9)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





object FfiConverterTypePlan: FfiConverterRustBuffer<Plan> {
    override fun read(buf: ByteBuffer) = try {
        Plan.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Plan) = 4UL

    override fun write(value: Plan, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





object FfiConverterTypePurchaseState: FfiConverterRustBuffer<PurchaseState> {
    override fun read(buf: ByteBuffer) = try {
        PurchaseState.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PurchaseState) = 4UL

    override fun write(value: PurchaseState, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





object FfiConverterTypeReportStatus: FfiConverterRustBuffer<ReportStatus> {
    override fun read(buf: ByteBuffer) = try {
        ReportStatus.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ReportStatus) = 4UL

    override fun write(value: ReportStatus, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





object FfiConverterTypeSeverity: FfiConverterRustBuffer<Severity> {
    override fun read(buf: ByteBuffer) = try {
        Severity.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Severity) = 4UL

    override fun write(value: Severity, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





object FfiConverterTypeTransport : FfiConverterRustBuffer<Transport>{
    override fun read(buf: ByteBuffer): Transport {
        return when(buf.getInt()) {
            1 -> Transport.Tor(
                FfiConverterOptionalString.read(buf),
                )
            2 -> Transport.Direct
            3 -> Transport.Custom(
                FfiConverterTypePerseverusTransport.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: Transport) = when(value) {
        is Transport.Tor -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterOptionalString.allocationSize(value.`socksProxy`)
            )
        }
        is Transport.Direct -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
            )
        }
        is Transport.Custom -> {
            // Add the size for the Int that specifies the variant plus the size needed for all fields
            (
                4UL
                + FfiConverterTypePerseverusTransport.allocationSize(value.`transport`)
            )
        }
    }

    override fun write(value: Transport, buf: ByteBuffer) {
        when(value) {
            is Transport.Tor -> {
                buf.putInt(1)
                FfiConverterOptionalString.write(value.`socksProxy`, buf)
                Unit
            }
            is Transport.Direct -> {
                buf.putInt(2)
                Unit
            }
            is Transport.Custom -> {
                buf.putInt(3)
                FfiConverterTypePerseverusTransport.write(value.`transport`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}




object TransportExceptionErrorHandler : UniffiRustCallStatusErrorHandler<TransportException> {
    override fun lift(errorBuf: RustBufferByValue): TransportException = FfiConverterTypeTransportError.lift(errorBuf)
}

object FfiConverterTypeTransportError : FfiConverterRustBuffer<TransportException> {
    override fun read(buf: ByteBuffer): TransportException {
        return when (buf.getInt()) {
            1 -> TransportException.Failed(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: TransportException): ULong {
        return when (value) {
            is TransportException.Failed -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: TransportException, buf: ByteBuffer) {
        when (value) {
            is TransportException.Failed -> {
                buf.putInt(1)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
        }.let { /* this makes the `when` an expression, which ensures it is exhaustive */ }
    }
}





object FfiConverterTypeTransportVerdict: FfiConverterRustBuffer<TransportVerdict> {
    override fun read(buf: ByteBuffer) = try {
        TransportVerdict.entries[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: TransportVerdict) = 4UL

    override fun write(value: TransportVerdict, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




object FfiConverterOptionalUInt: FfiConverterRustBuffer<kotlin.UInt?> {
    override fun read(buf: ByteBuffer): kotlin.UInt? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterUInt.read(buf)
    }

    override fun allocationSize(value: kotlin.UInt?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterUInt.allocationSize(value)
        }
    }

    override fun write(value: kotlin.UInt?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterUInt.write(value, buf)
        }
    }
}




object FfiConverterOptionalULong: FfiConverterRustBuffer<kotlin.ULong?> {
    override fun read(buf: ByteBuffer): kotlin.ULong? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterULong.read(buf)
    }

    override fun allocationSize(value: kotlin.ULong?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterULong.allocationSize(value)
        }
    }

    override fun write(value: kotlin.ULong?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterULong.write(value, buf)
        }
    }
}




object FfiConverterOptionalString: FfiConverterRustBuffer<kotlin.String?> {
    override fun read(buf: ByteBuffer): kotlin.String? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterString.read(buf)
    }

    override fun allocationSize(value: kotlin.String?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterString.allocationSize(value)
        }
    }

    override fun write(value: kotlin.String?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterString.write(value, buf)
        }
    }
}




object FfiConverterOptionalTypeRecommendation: FfiConverterRustBuffer<Recommendation?> {
    override fun read(buf: ByteBuffer): Recommendation? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeRecommendation.read(buf)
    }

    override fun allocationSize(value: Recommendation?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeRecommendation.allocationSize(value)
        }
    }

    override fun write(value: Recommendation?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeRecommendation.write(value, buf)
        }
    }
}




object FfiConverterOptionalTypeReportError: FfiConverterRustBuffer<ReportError?> {
    override fun read(buf: ByteBuffer): ReportError? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeReportError.read(buf)
    }

    override fun allocationSize(value: ReportError?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeReportError.allocationSize(value)
        }
    }

    override fun write(value: ReportError?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeReportError.write(value, buf)
        }
    }
}




object FfiConverterOptionalSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>?> {
    override fun read(buf: ByteBuffer): List<kotlin.Boolean>? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterSequenceBoolean.read(buf)
    }

    override fun allocationSize(value: List<kotlin.Boolean>?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterSequenceBoolean.allocationSize(value)
        }
    }

    override fun write(value: List<kotlin.Boolean>?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterSequenceBoolean.write(value, buf)
        }
    }
}




object FfiConverterSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>> {
    override fun read(buf: ByteBuffer): List<kotlin.Boolean> {
        val len = buf.getInt()
        return List<kotlin.Boolean>(len) {
            FfiConverterBoolean.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.Boolean>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterBoolean.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.Boolean>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterBoolean.write(it, buf)
        }
    }
}




object FfiConverterSequenceString: FfiConverterRustBuffer<List<kotlin.String>> {
    override fun read(buf: ByteBuffer): List<kotlin.String> {
        val len = buf.getInt()
        return List<kotlin.String>(len) {
            FfiConverterString.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.String>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterString.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.String>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterString.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypeCircuitExits: FfiConverterRustBuffer<List<CircuitExits>> {
    override fun read(buf: ByteBuffer): List<CircuitExits> {
        val len = buf.getInt()
        return List<CircuitExits>(len) {
            FfiConverterTypeCircuitExits.read(buf)
        }
    }

    override fun allocationSize(value: List<CircuitExits>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeCircuitExits.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<CircuitExits>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeCircuitExits.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypeFinding: FfiConverterRustBuffer<List<Finding>> {
    override fun read(buf: ByteBuffer): List<Finding> {
        val len = buf.getInt()
        return List<Finding>(len) {
            FfiConverterTypeFinding.read(buf)
        }
    }

    override fun allocationSize(value: List<Finding>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeFinding.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Finding>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeFinding.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypeHeader: FfiConverterRustBuffer<List<Header>> {
    override fun read(buf: ByteBuffer): List<Header> {
        val len = buf.getInt()
        return List<Header>(len) {
            FfiConverterTypeHeader.read(buf)
        }
    }

    override fun allocationSize(value: List<Header>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeHeader.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Header>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeHeader.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypeInputRef: FfiConverterRustBuffer<List<InputRef>> {
    override fun read(buf: ByteBuffer): List<InputRef> {
        val len = buf.getInt()
        return List<InputRef>(len) {
            FfiConverterTypeInputRef.read(buf)
        }
    }

    override fun allocationSize(value: List<InputRef>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypeInputRef.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<InputRef>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeInputRef.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypePackInfo: FfiConverterRustBuffer<List<PackInfo>> {
    override fun read(buf: ByteBuffer): List<PackInfo> {
        val len = buf.getInt()
        return List<PackInfo>(len) {
            FfiConverterTypePackInfo.read(buf)
        }
    }

    override fun allocationSize(value: List<PackInfo>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypePackInfo.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<PackInfo>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypePackInfo.write(it, buf)
        }
    }
}




object FfiConverterSequenceTypePrivacyReport: FfiConverterRustBuffer<List<PrivacyReport>> {
    override fun read(buf: ByteBuffer): List<PrivacyReport> {
        val len = buf.getInt()
        return List<PrivacyReport>(len) {
            FfiConverterTypePrivacyReport.read(buf)
        }
    }

    override fun allocationSize(value: List<PrivacyReport>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.sumOf { FfiConverterTypePrivacyReport.allocationSize(it) }
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<PrivacyReport>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypePrivacyReport.write(it, buf)
        }
    }
}


/**
 * Check that `transport` sends requests with different circuit tags over
 * different Tor circuits, against `endpoint` (the server's clearnet
 * `https://` address; a `.onion` has no exit relay to compare).
 *
 * Sends `circuits` × 2 requests (`circuits` between 4 and 32; 8 is a good
 * choice). Blocking: Tor builds a circuit per tag, so it takes a while.
 */
@Throws(PerseverusException::class)
actual fun `checkTransport`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck {
    return FfiConverterTypeTransportCheck.lift(uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_func_check_transport(
            FfiConverterString.lower(`endpoint`),
            FfiConverterTypePerseverusTransport.lower(`transport`),
            FfiConverterUInt.lower(`circuits`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * The fewest decoys per input `analyze_inputs` accepts (8 is recommended).
 */
actual fun `minDecoysPerInput`(): kotlin.UInt {
    return FfiConverterUInt.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.INSTANCE.uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
            uniffiRustCallStatus,
        )
    })
}


// Async support