

@file:Suppress("RemoveRedundantBackticks")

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

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import android.os.Build
import androidx.annotation.RequiresApi
import okio.utf8Size


internal typealias Pointer = com.sun.jna.Pointer
internal val NullPointer: Pointer? = com.sun.jna.Pointer.NULL
internal fun Pointer.toLong(): Long = Pointer.nativeValue(this)
internal fun kotlin.Long.toPointer() = com.sun.jna.Pointer(this)


@kotlin.jvm.JvmInline
value class ByteBuffer(private val inner: java.nio.ByteBuffer) {
    init {
        inner.order(java.nio.ByteOrder.BIG_ENDIAN)
    }

    fun internal() = inner

    fun limit() = inner.limit()

    fun position() = inner.position()

    fun hasRemaining() = inner.hasRemaining()

    fun get() = inner.get()

    fun get(bytesToRead: Int): ByteArray = ByteArray(bytesToRead).apply(inner::get)

    fun getShort() = inner.getShort()

    fun getInt() = inner.getInt()

    fun getLong() = inner.getLong()

    fun getFloat() = inner.getFloat()

    fun getDouble() = inner.getDouble()



    fun put(value: Byte) {
        inner.put(value)
    }

    fun put(src: ByteArray) {
        inner.put(src)
    }

    fun putShort(value: Short) {
        inner.putShort(value)
    }

    fun putInt(value: Int) {
        inner.putInt(value)
    }

    fun putLong(value: Long) {
        inner.putLong(value)
    }

    fun putFloat(value: Float) {
        inner.putFloat(value)
    }

    fun putDouble(value: Double) {
        inner.putDouble(value)
    }


    fun writeUtf8(value: String) {
        Charsets.UTF_8.newEncoder().run {
            onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
            encode(java.nio.CharBuffer.wrap(value), inner, false)
        }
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

@Structure.FieldOrder("capacity", "len", "data")
open class RustBufferStruct(
    // Note: `capacity` and `len` are actually `ULong` values, but JVM only supports signed values.
    // When dealing with these fields, make sure to call `toULong()`.
    @JvmField internal var capacity: Long,
    @JvmField internal var len: Long,
    @JvmField internal var data: Pointer?,
) : Structure() {
    constructor(): this(0.toLong(), 0.toLong(), null)

    class ByValue(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByValue {
        constructor(): this(0.toLong(), 0.toLong(), null)
    }

    /**
     * The equivalent of the `*mut RustBuffer` type.
     * Required for callbacks taking in an out pointer.
     *
     * Size is the sum of all values in the struct.
     */
    class ByReference(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByReference {
        constructor(): this(0.toLong(), 0.toLong(), null)
    }
}

typealias RustBuffer = RustBufferStruct
typealias RustBufferByValue = RustBufferStruct.ByValue

internal fun RustBuffer.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

internal fun RustBufferByValue.asByteBuffer(): ByteBuffer? {
    require(this.len <= Int.MAX_VALUE) {
        val length = this.len
        "cannot handle RustBuffer longer than Int.MAX_VALUE bytes: length is $length"
    }
    return ByteBuffer(data?.getByteBuffer(0L, this.len) ?: return null)
}

internal class RustBufferByReference : com.sun.jna.ptr.ByReference(16)
internal fun RustBufferByReference.setValue(value: RustBufferByValue) {
    // NOTE: The offsets are as they are in the C-like struct.
    val pointer = getPointer()
    pointer.setLong(0, value.capacity)
    pointer.setLong(8, value.len)
    pointer.setPointer(16, value.data)
}
internal fun RustBufferByReference.getValue(): RustBufferByValue {
    val pointer = getPointer()
    val value = RustBufferByValue()
    value.writeField("capacity", pointer.getLong(0))
    value.writeField("len", pointer.getLong(8))
    value.writeField("data", pointer.getLong(16))
    return value
}



// This is a helper for safely passing byte references into the rust code.
// It's not actually used at the moment, because there aren't many things that you
// can take a direct pointer to in the JVM, and if we're going to copy something
// then we might as well copy it into a `RustBuffer`. But it's here for API
// completeness.

@Structure.FieldOrder("len", "data")
internal open class ForeignBytesStruct : Structure() {
    @JvmField internal var len: Int = 0
    @JvmField internal var data: Pointer? = null

    internal class ByValue : ForeignBytes(), Structure.ByValue
}
internal typealias ForeignBytes = ForeignBytesStruct
internal typealias ForeignBytesByValue = ForeignBytesStruct.ByValue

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

@Structure.FieldOrder("code", "errorBuf")
internal open class UniffiRustCallStatusStruct(
    @JvmField internal var code: Byte,
    @JvmField internal var errorBuf: RustBufferByValue,
) : Structure() {
    constructor(): this(0.toByte(), RustBufferByValue())

    internal class ByValue(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByValue {
        constructor(): this(0.toByte(), RustBufferByValue())
    }
    internal class ByReference(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByReference {
        constructor(): this(0.toByte(), RustBufferByValue())
    }
}

internal typealias UniffiRustCallStatus = UniffiRustCallStatusStruct.ByReference
internal typealias UniffiRustCallStatusByValue = UniffiRustCallStatusStruct.ByValue

internal object UniffiRustCallStatusHelper {
    fun allocValue() = UniffiRustCallStatusByValue()
    fun <U> withReference(block: (UniffiRustCallStatus) -> U): U {
        val status = UniffiRustCallStatus()
        return block(status)
    }
}

internal class UniffiHandleMap<T: Any> {
    private val map = java.util.concurrent.ConcurrentHashMap<Long, T>()
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        map[handle] = obj
        return handle
    }

    // Get an object from the handle map
    fun get(handle: Long): T {
        return map[handle] ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    fun remove(handle: Long): T {
        return map.remove(handle) ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }
}

typealias ByteByReference = com.sun.jna.ptr.ByteByReference

typealias DoubleByReference = com.sun.jna.ptr.DoubleByReference

typealias FloatByReference = com.sun.jna.ptr.FloatByReference

typealias IntByReference = com.sun.jna.ptr.IntByReference

typealias LongByReference = com.sun.jna.ptr.LongByReference

typealias PointerByReference = com.sun.jna.ptr.PointerByReference

typealias ShortByReference = com.sun.jna.ptr.ShortByReference

// Contains loading, initialization code,
// and the FFI Function declarations in a com.sun.jna.Library.

// Define FFI callback types
internal interface UniffiRustFutureContinuationCallback: com.sun.jna.Callback {
    fun callback(`data`: Long,`pollResult`: Byte,)
}
internal interface UniffiForeignFutureFree: com.sun.jna.Callback {
    fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceFree: com.sun.jna.Callback {
    fun callback(`handle`: Long,)
}
@Structure.FieldOrder("handle", "free")
internal open class UniffiForeignFutureStruct(
    @JvmField internal var `handle`: Long,
    @JvmField internal var `free`: UniffiForeignFutureFree?,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `handle` = 0.toLong(),
        
        `free` = null,
        
    )

    internal class UniffiByValue(
        `handle`: Long,
        `free`: UniffiForeignFutureFree?,
    ): UniffiForeignFuture(`handle`,`free`,), Structure.ByValue
}

internal typealias UniffiForeignFuture = UniffiForeignFutureStruct

internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFuture) {
    `handle` = other.`handle`
    `free` = other.`free`
}
internal fun UniffiForeignFuture.uniffiSetValue(other: UniffiForeignFutureUniffiByValue) {
    `handle` = other.`handle`
    `free` = other.`free`
}

internal typealias UniffiForeignFutureUniffiByValue = UniffiForeignFutureStruct.UniffiByValue
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU8Struct(
    @JvmField internal var `returnValue`: Byte,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU8 = UniffiForeignFutureStructU8Struct

internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU8.uniffiSetValue(other: UniffiForeignFutureStructU8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU8UniffiByValue = UniffiForeignFutureStructU8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU8: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI8Struct(
    @JvmField internal var `returnValue`: Byte,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toByte(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Byte,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI8(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI8 = UniffiForeignFutureStructI8Struct

internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI8.uniffiSetValue(other: UniffiForeignFutureStructI8UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI8UniffiByValue = UniffiForeignFutureStructI8Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI8: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU16Struct(
    @JvmField internal var `returnValue`: Short,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU16 = UniffiForeignFutureStructU16Struct

internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU16.uniffiSetValue(other: UniffiForeignFutureStructU16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU16UniffiByValue = UniffiForeignFutureStructU16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU16: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI16Struct(
    @JvmField internal var `returnValue`: Short,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toShort(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Short,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI16(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI16 = UniffiForeignFutureStructI16Struct

internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI16.uniffiSetValue(other: UniffiForeignFutureStructI16UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI16UniffiByValue = UniffiForeignFutureStructI16Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI16: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU32Struct(
    @JvmField internal var `returnValue`: Int,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU32 = UniffiForeignFutureStructU32Struct

internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU32.uniffiSetValue(other: UniffiForeignFutureStructU32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU32UniffiByValue = UniffiForeignFutureStructU32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU32: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI32Struct(
    @JvmField internal var `returnValue`: Int,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Int,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI32 = UniffiForeignFutureStructI32Struct

internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI32.uniffiSetValue(other: UniffiForeignFutureStructI32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI32UniffiByValue = UniffiForeignFutureStructI32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI32: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU64Struct(
    @JvmField internal var `returnValue`: Long,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructU64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructU64 = UniffiForeignFutureStructU64Struct

internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructU64.uniffiSetValue(other: UniffiForeignFutureStructU64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructU64UniffiByValue = UniffiForeignFutureStructU64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteU64: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI64Struct(
    @JvmField internal var `returnValue`: Long,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.toLong(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Long,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructI64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructI64 = UniffiForeignFutureStructI64Struct

internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructI64.uniffiSetValue(other: UniffiForeignFutureStructI64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructI64UniffiByValue = UniffiForeignFutureStructI64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteI64: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF32Struct(
    @JvmField internal var `returnValue`: Float,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.0f,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Float,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF32(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF32 = UniffiForeignFutureStructF32Struct

internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF32.uniffiSetValue(other: UniffiForeignFutureStructF32UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF32UniffiByValue = UniffiForeignFutureStructF32Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF32: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF64Struct(
    @JvmField internal var `returnValue`: Double,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = 0.0,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Double,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructF64(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructF64 = UniffiForeignFutureStructF64Struct

internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructF64.uniffiSetValue(other: UniffiForeignFutureStructF64UniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructF64UniffiByValue = UniffiForeignFutureStructF64Struct.UniffiByValue
internal interface UniffiForeignFutureCompleteF64: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructPointerStruct(
    @JvmField internal var `returnValue`: Pointer?,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = NullPointer,
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: Pointer?,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructPointer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructPointer = UniffiForeignFutureStructPointerStruct

internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructPointer.uniffiSetValue(other: UniffiForeignFutureStructPointerUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructPointerUniffiByValue = UniffiForeignFutureStructPointerStruct.UniffiByValue
internal interface UniffiForeignFutureCompletePointer: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructPointerUniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructRustBufferStruct(
    @JvmField internal var `returnValue`: RustBufferByValue,
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `returnValue` = RustBufferHelper.allocValue(),
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `returnValue`: RustBufferByValue,
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructRustBuffer(`returnValue`,`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructRustBuffer = UniffiForeignFutureStructRustBufferStruct

internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBuffer) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructRustBuffer.uniffiSetValue(other: UniffiForeignFutureStructRustBufferUniffiByValue) {
    `returnValue` = other.`returnValue`
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructRustBufferUniffiByValue = UniffiForeignFutureStructRustBufferStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteRustBuffer: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructRustBufferUniffiByValue,)
}
@Structure.FieldOrder("callStatus")
internal open class UniffiForeignFutureStructVoidStruct(
    @JvmField internal var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `callStatus` = UniffiRustCallStatusHelper.allocValue(),
        
    )

    internal class UniffiByValue(
        `callStatus`: UniffiRustCallStatusByValue,
    ): UniffiForeignFutureStructVoid(`callStatus`,), Structure.ByValue
}

internal typealias UniffiForeignFutureStructVoid = UniffiForeignFutureStructVoidStruct

internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoid) {
    `callStatus` = other.`callStatus`
}
internal fun UniffiForeignFutureStructVoid.uniffiSetValue(other: UniffiForeignFutureStructVoidUniffiByValue) {
    `callStatus` = other.`callStatus`
}

internal typealias UniffiForeignFutureStructVoidUniffiByValue = UniffiForeignFutureStructVoidStruct.UniffiByValue
internal interface UniffiForeignFutureCompleteVoid: com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructVoidUniffiByValue,)
}
internal interface UniffiCallbackInterfacePerseverusTransportMethod0: com.sun.jna.Callback {
    fun callback(`uniffiHandle`: Long,`request`: RustBufferByValue,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,)
}
@Structure.FieldOrder("send", "uniffiFree")
internal open class UniffiVTableCallbackInterfacePerseverusTransportStruct(
    @JvmField internal var `send`: UniffiCallbackInterfacePerseverusTransportMethod0?,
    @JvmField internal var `uniffiFree`: UniffiCallbackInterfaceFree?,
) : com.sun.jna.Structure() {
    constructor(): this(
        
        `send` = null,
        
        `uniffiFree` = null,
        
    )

    internal class UniffiByValue(
        `send`: UniffiCallbackInterfacePerseverusTransportMethod0?,
        `uniffiFree`: UniffiCallbackInterfaceFree?,
    ): UniffiVTableCallbackInterfacePerseverusTransport(`send`,`uniffiFree`,), Structure.ByValue
}

internal typealias UniffiVTableCallbackInterfacePerseverusTransport = UniffiVTableCallbackInterfacePerseverusTransportStruct

internal fun UniffiVTableCallbackInterfacePerseverusTransport.uniffiSetValue(other: UniffiVTableCallbackInterfacePerseverusTransport) {
    `send` = other.`send`
    `uniffiFree` = other.`uniffiFree`
}
internal fun UniffiVTableCallbackInterfacePerseverusTransport.uniffiSetValue(other: UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue) {
    `send` = other.`send`
    `uniffiFree` = other.`uniffiFree`
}

internal typealias UniffiVTableCallbackInterfacePerseverusTransportUniffiByValue = UniffiVTableCallbackInterfacePerseverusTransportStruct.UniffiByValue































































































@Synchronized
private fun findLibraryName(componentName: String): String {
    val libOverride = System.getProperty("uniffi.component.$componentName.libraryOverride")
    if (libOverride != null) {
        return libOverride
    }
    return "perseverus_sdk"
}

private inline fun <reified Lib : Library> loadIndirect(
    componentName: String
): Lib {
    return Native.load<Lib>(findLibraryName(componentName), Lib::class.java)
}

// A JNA Library to expose the extern-C FFI definitions.
// This is an implementation detail which will be called internally by the public API.

internal interface UniffiLib : Library {
    companion object {
        internal val INSTANCE: UniffiLib by lazy {
            loadIndirect<UniffiLib>(componentName = "perseverus_sdk")
                .also { lib: UniffiLib ->
                    uniffiCheckContractApiVersion(lib)
                    uniffiCheckApiChecksums(lib)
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

private fun uniffiCheckContractApiVersion(lib: UniffiLib) {
    // Get the bindings contract version from our ComponentInterface
    val bindings_contract_version = 26
    // Get the scaffolding contract version by calling the into the dylib
    val scaffolding_contract_version = lib.ffi_perseverus_sdk_uniffi_contract_version()
    if (bindings_contract_version != scaffolding_contract_version) {
        throw RuntimeException("UniFFI contract version mismatch: try cleaning and rebuilding your project")
    }
}


private fun uniffiCheckApiChecksums(lib: UniffiLib) {
    if (lib.uniffi_perseverus_sdk_checksum_func_check_transport() != 17302.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_func_min_decoys_per_input() != 28353.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase() != 5690.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs() != 26387.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens() != 51389.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_current_month() != 44141.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades() != 26906.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_import_pack() != 24537.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_list_packs() != 10399.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases() != 42008.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status() != 20954.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_redeem() != 16007.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey() != 21715.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverus_token_balance() != 32795.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_method_perseverustransport_send() != 21988.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if (lib.uniffi_perseverus_sdk_checksum_constructor_perseverus_connect() != 52273.toShort()) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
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
// The fallback Jna cleaner, which is available for both Android, and the JVM.
private class UniffiJnaCleaner : UniffiCleaner {
    private val cleaner = com.sun.jna.internal.Cleaner.getCleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        UniffiJnaCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

private class UniffiJnaCleanable(
    private val cleanable: com.sun.jna.internal.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private class UniffiCleanerAction(private val disposable: Disposable): Runnable {
    override fun run() {
        disposable.destroy()
    }
}

// The SystemCleaner, available from API Level 33.
// Some API Level 33 OSes do not support using it, so we require API Level 34.
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleaner : UniffiCleaner {
    private val cleaner = android.system.SystemCleaner.cleaner()

    override fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable =
        AndroidSystemCleanable(cleaner.register(resource, UniffiCleanerAction(disposable)))
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleanable(
    private val cleanable: java.lang.ref.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        try {
            return AndroidSystemCleaner()
        } catch (_: IllegalAccessError) {
            // (For Compose preview) Fallback to UniffiJnaCleaner if AndroidSystemCleaner is
            // unavailable, even for API level 34 or higher.
        }
    }
    return UniffiJnaCleaner()
}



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
    internal object `send`: UniffiCallbackInterfacePerseverusTransportMethod0 {
        override fun callback (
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
    }
    internal object uniffiFree: UniffiCallbackInterfaceFree {
        override fun callback(handle: Long) {
            FfiConverterTypePerseverusTransport.handleMap.remove(handle)
        }
    }

    internal val vtable = UniffiVTableCallbackInterfacePerseverusTransport(
        `send`,
        uniffiFree,
    )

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