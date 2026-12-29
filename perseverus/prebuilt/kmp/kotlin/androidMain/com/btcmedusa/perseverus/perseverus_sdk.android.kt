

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
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext


internal typealias Pointer = com.sun.jna.Pointer
internal val NullPointer: Pointer? = com.sun.jna.Pointer.NULL
internal fun Pointer.toLong(): Long = Pointer.nativeValue(this)
internal fun kotlin.Long.toPointer() = com.sun.jna.Pointer(this)


@kotlin.jvm.JvmInline
public value class ByteBuffer(private val inner: java.nio.ByteBuffer) {
    init {
        inner.order(java.nio.ByteOrder.BIG_ENDIAN)
    }

    public fun internal(): java.nio.ByteBuffer = inner

    public fun limit(): Int = inner.limit()

    public fun position(): Int = inner.position()

    public fun hasRemaining(): Boolean = inner.hasRemaining()

    public fun get(): Byte = inner.get()

    public fun get(bytesToRead: Int): ByteArray = ByteArray(bytesToRead).apply(inner::get)

    public fun getShort(): Short = inner.getShort()

    public fun getInt(): Int = inner.getInt()

    public fun getLong(): Long = inner.getLong()

    public fun getFloat(): Float = inner.getFloat()

    public fun getDouble(): Double = inner.getDouble()

    public fun put(value: Byte) {
        inner.put(value)
    }

    public fun put(src: ByteArray) {
        inner.put(src)
    }

    public fun putShort(value: Short) {
        inner.putShort(value)
    }

    public fun putInt(value: Int) {
        inner.putInt(value)
    }

    public fun putLong(value: Long) {
        inner.putLong(value)
    }

    public fun putFloat(value: Float) {
        inner.putFloat(value)
    }

    public fun putDouble(value: Double) {
        inner.putDouble(value)
    }
}
public fun RustBuffer.setValue(array: RustBufferByValue) {
    this.data = array.data
    this.len = array.len
    this.capacity = array.capacity
}

internal object RustBufferHelper {
    internal fun allocValue(size: ULong = 0UL): RustBufferByValue = uniffiRustCall { status ->
        // Note: need to convert the size to a `Long` value to make this work with JVM.
        UniffiLib.ffi_perseverus_sdk_rustbuffer_alloc(size.toLong(), status)
    }.also {
        if(it.data == null) {
            throw RuntimeException("RustBuffer.alloc() returned null data pointer (size=${size})")
        }
    }

    internal fun free(buf: RustBufferByValue) = uniffiRustCall { status ->
        UniffiLib.ffi_perseverus_sdk_rustbuffer_free(buf, status)
    }
}

@Structure.FieldOrder("capacity", "len", "data")
public open class RustBufferStruct(
    // Note: `capacity` and `len` are actually `ULong` values, but JVM only supports signed values.
    // When dealing with these fields, make sure to call `toULong()`.
    @JvmField public var capacity: Long,
    @JvmField public var len: Long,
    @JvmField public var data: Pointer?,
) : Structure() {
    public constructor(): this(0.toLong(), 0.toLong(), null)

    public class ByValue(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByValue {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }

    /**
     * The equivalent of the `*mut RustBuffer` type.
     * Required for callbacks taking in an out pointer.
     *
     * Size is the sum of all values in the struct.
     */
    public class ByReference(
        capacity: Long,
        len: Long,
        data: Pointer?,
    ): RustBuffer(capacity, len, data), Structure.ByReference {
        public constructor(): this(0.toLong(), 0.toLong(), null)
    }
}

public typealias RustBuffer = RustBufferStruct
public typealias RustBufferByValue = RustBufferStruct.ByValue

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

// This is a helper for safely passing byte references into the rust code.
// It's not actually used at the moment, because there aren't many things that you
// can take a direct pointer to in the JVM, and if we're going to copy something
// then we might as well copy it into a `RustBuffer`. But it's here for API
// completeness.

@Structure.FieldOrder("len", "data")
internal open class ForeignBytesStruct : Structure() {
    @JvmField var len: Int = 0
    @JvmField var data: Pointer? = null

    internal class ByValue : ForeignBytes(), Structure.ByValue
}
internal typealias ForeignBytes = ForeignBytesStruct
internal typealias ForeignBytesByValue = ForeignBytesStruct.ByValue

public interface FfiConverter<KotlinType, FfiType> {
    // Convert an FFI type to a Kotlin type
    public fun lift(value: FfiType): KotlinType

    // Convert an Kotlin type to an FFI type
    public fun lower(value: KotlinType): FfiType

    // Read a Kotlin type from a `ByteBuffer`
    public fun read(buf: ByteBuffer): KotlinType

    // Calculate bytes to allocate when creating a `RustBuffer`
    //
    // This must return at least as many bytes as the write() function will
    // write. It can return more bytes than needed, for example when writing
    // Strings we can't know the exact bytes needed until we the UTF-8
    // encoding, so we pessimistically allocate the largest size possible (3
    // bytes per codepoint).  Allocating extra bytes is not really a big deal
    // because the `RustBuffer` is short-lived.
    public fun allocationSize(value: KotlinType): ULong

    // Write a Kotlin type to a `ByteBuffer`
    public fun write(value: KotlinType, buf: ByteBuffer)

    // Lower a value into a `RustBuffer`
    //
    // This method lowers a value into a `RustBuffer` rather than the normal
    // FfiType.  It's used by the callback interface code.  Callback interface
    // returns are always serialized into a `RustBuffer` regardless of their
    // normal FFI type.
    public fun lowerIntoRustBuffer(value: KotlinType): RustBufferByValue {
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
    public fun liftFromRustBuffer(rbuf: RustBufferByValue): KotlinType {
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
public interface FfiConverterRustBuffer<KotlinType>: FfiConverter<KotlinType, RustBufferByValue> {
    override fun lift(value: RustBufferByValue): KotlinType = liftFromRustBuffer(value)
    override fun lower(value: KotlinType): RustBufferByValue = lowerIntoRustBuffer(value)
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
public interface UniffiRustCallStatusErrorHandler<E> {
    public fun lift(errorBuf: RustBufferByValue): E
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
public object UniffiNullRustCallStatusErrorHandler: UniffiRustCallStatusErrorHandler<InternalException> {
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
    @JvmField public var code: Byte,
    @JvmField public var errorBuf: RustBufferByValue,
) : Structure() {
    internal constructor(): this(0.toByte(), RustBufferByValue())

    internal class ByValue(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByValue {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
    internal class ByReference(
        code: Byte,
        errorBuf: RustBufferByValue,
    ): UniffiRustCallStatusStruct(code, errorBuf), Structure.ByReference {
        internal constructor(): this(0.toByte(), RustBufferByValue())
    }
}

internal typealias UniffiRustCallStatus = UniffiRustCallStatusStruct.ByReference
internal typealias UniffiRustCallStatusByValue = UniffiRustCallStatusStruct.ByValue

internal object UniffiRustCallStatusHelper {
    internal fun allocValue() = UniffiRustCallStatusByValue()
    internal fun <U> withReference(block: (UniffiRustCallStatus) -> U): U {
        val status = UniffiRustCallStatus()
        return block(status)
    }
}

internal class UniffiHandleMap<T: Any> {
    private val map = java.util.concurrent.ConcurrentHashMap<Long, T>()
    private val counter: kotlinx.atomicfu.AtomicLong = kotlinx.atomicfu.atomic(1L)

    internal val size: Int
        get() = map.size

    // Insert a new object into the handle map and get a handle for it
    internal fun insert(obj: T): Long {
        val handle = counter.getAndAdd(1)
        map[handle] = obj
        return handle
    }

    // Get an object from the handle map
    internal fun get(handle: Long): T {
        return map[handle] ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    // Remove an entry from the handlemap and get the Kotlin object back
    internal fun remove(handle: Long): T {
        return map.remove(handle) ?: throw InternalException("UniffiHandleMap.remove: Invalid handle")
    }
}

internal typealias ByteByReference = com.sun.jna.ptr.ByteByReference
internal typealias DoubleByReference = com.sun.jna.ptr.DoubleByReference
internal typealias FloatByReference = com.sun.jna.ptr.FloatByReference
internal typealias IntByReference = com.sun.jna.ptr.IntByReference
internal typealias LongByReference = com.sun.jna.ptr.LongByReference
internal typealias PointerByReference = com.sun.jna.ptr.PointerByReference
internal typealias ShortByReference = com.sun.jna.ptr.ShortByReference

// Contains loading, initialization code,
// and the FFI Function declarations in a com.sun.jna.Library.

// Define FFI callback types
internal interface UniffiRustFutureContinuationCallback: com.sun.jna.Callback {
    public fun callback(`data`: Long,`pollResult`: Byte,)
}
internal interface UniffiForeignFutureFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceFree: com.sun.jna.Callback {
    public fun callback(`handle`: Long,)
}
@Structure.FieldOrder("handle", "free")
internal open class UniffiForeignFutureStruct(
    @JvmField public var `handle`: Long,
    @JvmField public var `free`: UniffiForeignFutureFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI8Struct(
    @JvmField public var `returnValue`: Byte,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI8UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI16Struct(
    @JvmField public var `returnValue`: Short,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI16UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI32Struct(
    @JvmField public var `returnValue`: Int,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructU64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructU64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructI64Struct(
    @JvmField public var `returnValue`: Long,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructI64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF32Struct(
    @JvmField public var `returnValue`: Float,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF32UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructF64Struct(
    @JvmField public var `returnValue`: Double,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructF64UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructPointerStruct(
    @JvmField public var `returnValue`: Pointer?,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructPointerUniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureStructRustBufferStruct(
    @JvmField public var `returnValue`: RustBufferByValue,
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructRustBufferUniffiByValue,)
}
@Structure.FieldOrder("callStatus")
internal open class UniffiForeignFutureStructVoidStruct(
    @JvmField public var `callStatus`: UniffiRustCallStatusByValue,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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
    public fun callback(`callbackData`: Long,`result`: UniffiForeignFutureStructVoidUniffiByValue,)
}
internal interface UniffiCallbackInterfacePerseverusTransportMethod0: com.sun.jna.Callback {
    public fun callback(`uniffiHandle`: Long,`request`: RustBufferByValue,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,)
}
@Structure.FieldOrder("send", "uniffiFree")
internal open class UniffiVTableCallbackInterfacePerseverusTransportStruct(
    @JvmField public var `send`: UniffiCallbackInterfacePerseverusTransportMethod0?,
    @JvmField public var `uniffiFree`: UniffiCallbackInterfaceFree?,
) : com.sun.jna.Structure() {
    internal constructor(): this(
        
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

// For large crates we prevent `MethodTooLargeException` (see #2340)
// N.B. the name of the extension is very misleading, since it is 
// rather `InterfaceTooLargeException`, caused by too many methods 
// in the interface for large crates.
//
// By splitting the otherwise huge interface into two parts
// * UniffiLib 
// * IntegrityCheckingUniffiLib (this)
// we allow for ~2x as many methods in the UniffiLib interface.
// 
// The `ffi_uniffi_contract_version` method and all checksum methods are put 
// into `IntegrityCheckingUniffiLib` and these methods are called only once,
// when the library is loaded.
internal object IntegrityCheckingUniffiLib : Library {
    init {
        Native.register(IntegrityCheckingUniffiLib::class.java, findLibraryName("perseverus_sdk"))
        uniffiCheckContractApiVersion()
        uniffiCheckApiChecksums()
    }

    private fun uniffiCheckContractApiVersion() {
        // Get the bindings contract version from our ComponentInterface
        val bindingsContractVersion = 29
        // Get the scaffolding contract version by calling the into the dylib
        val scaffoldingContractVersion = ffi_perseverus_sdk_uniffi_contract_version()
        if (bindingsContractVersion != scaffoldingContractVersion) {
            throw RuntimeException("UniFFI contract version mismatch: try cleaning and rebuilding your project")
        }
    }
    private fun uniffiCheckApiChecksums() {
        if (uniffi_perseverus_sdk_checksum_func_check_transport() != 60184.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_func_check_transport_async() != 26734.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_func_connect_async() != 10297.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_func_min_decoys_per_input() != 28353.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase() != 5690.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase_async() != 49106.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs() != 26387.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs_async() != 11433.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens() != 51389.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens_async() != 34564.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_current_month() != 44141.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_current_month_async() != 60280.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades() != 26906.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades_async() != 29971.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_import_pack() != 24537.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_import_pack_async() != 49648.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_list_packs() != 10399.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_list_packs_async() != 62754.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases() != 42008.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases_async() != 4126.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status() != 20954.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status_async() != 28211.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_redeem() != 16007.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_redeem_async() != 65273.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey() != 21715.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_token_balance() != 32795.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverus_token_balance_async() != 10955.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_method_perseverustransport_send() != 21988.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
        if (uniffi_perseverus_sdk_checksum_constructor_perseverus_connect() != 52273.toShort()) {
            throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
        }
    }

    // Integrity check functions only
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_func_check_transport(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_func_check_transport_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_func_connect_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_func_min_decoys_per_input(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_current_month(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_current_month_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_import_pack(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_import_pack_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_list_packs(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_list_packs_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_redeem(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_redeem_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_token_balance(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverus_token_balance_async(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_method_perseverustransport_send(
    ): Short
    @JvmStatic
    external fun uniffi_perseverus_sdk_checksum_constructor_perseverus_connect(
    ): Short
    @JvmStatic
    external fun ffi_perseverus_sdk_uniffi_contract_version(
    ): Int
}

// A JNA Library to expose the extern-C FFI definitions.
// This is an implementation detail which will be called internally by the public API.
internal object UniffiLib : Library {

    init {
        IntegrityCheckingUniffiLib
        Native.register(UniffiLib::class.java, findLibraryName("perseverus_sdk"))
        // No need to check the contract version and checksums, since 
        // we already did that with `IntegrityCheckingUniffiLib` above.
        uniffiCallbackInterfacePerseverusTransport.register(this)
    }
    // The Cleaner for the whole library
    internal val CLEANER: UniffiCleaner by lazy {
        UniffiCleaner.create()
    }
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_clone_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_free_perseverus(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
        `config`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_add_purchase_async(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        `plan`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
        `ptr`: Pointer?,
        `inputs`: RustBufferByValue,
        `options`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs_async(
        `ptr`: Pointer?,
        `inputs`: RustBufferByValue,
        `options`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
        `ptr`: Pointer?,
        `method`: RustBufferByValue,
        `plan`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens_async(
        `ptr`: Pointer?,
        `method`: RustBufferByValue,
        `plan`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_current_month(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_current_month_async(
        `ptr`: Pointer?,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades_async(
        `ptr`: Pointer?,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
        `ptr`: Pointer?,
        `blob`: RustBufferByValue,
        `method`: RustBufferByValue,
        `spent`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_import_pack_async(
        `ptr`: Pointer?,
        `blob`: RustBufferByValue,
        `method`: RustBufferByValue,
        `spent`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_list_packs_async(
        `ptr`: Pointer?,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases_async(
        `ptr`: Pointer?,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_purchase_status_async(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_redeem(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_redeem_async(
        `ptr`: Pointer?,
        `purchaseId`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverus_token_balance_async(
        `ptr`: Pointer?,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_clone_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_free_perseverustransport(
        `ptr`: Pointer?,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(
        `vtable`: UniffiVTableCallbackInterfacePerseverusTransport,
    ): Unit
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_method_perseverustransport_send(
        `ptr`: Pointer?,
        `request`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_func_check_transport(
        `endpoint`: RustBufferByValue,
        `transport`: Pointer?,
        `circuits`: Int,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_func_check_transport_async(
        `endpoint`: RustBufferByValue,
        `transport`: Pointer?,
        `circuits`: Int,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_func_connect_async(
        `config`: RustBufferByValue,
    ): Long
    @JvmStatic
    external fun uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_perseverus_sdk_rustbuffer_alloc(
        `size`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_perseverus_sdk_rustbuffer_from_bytes(
        `bytes`: ForeignBytesByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_perseverus_sdk_rustbuffer_free(
        `buf`: RustBufferByValue,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rustbuffer_reserve(
        `buf`: RustBufferByValue,
        `additional`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_u8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_u8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_u8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_i8(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_i8(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_i8(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Byte
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_u16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_u16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_u16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_i16(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_i16(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_i16(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Short
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_u32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_u32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_u32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_i32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_i32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_i32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Int
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_u64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_u64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_u64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_i64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_i64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_i64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Long
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_f32(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_f32(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_f32(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Float
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_f64(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_f64(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_f64(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Double
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_pointer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_pointer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_pointer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Pointer?
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_rust_buffer(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_rust_buffer(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_rust_buffer(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): RustBufferByValue
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_poll_void(
        `handle`: Long,
        `callback`: UniffiRustFutureContinuationCallback,
        `callbackData`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_cancel_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_free_void(
        `handle`: Long,
    ): Unit
    @JvmStatic
    external fun ffi_perseverus_sdk_rust_future_complete_void(
        `handle`: Long,
        uniffiCallStatus: UniffiRustCallStatus,
    ): Unit
}

public fun uniffiEnsureInitialized() {
    UniffiLib
}

// Public interface members begin here.

internal const val IDX_CALLBACK_FREE = 0
// Callback return codes
internal const val UNIFFI_CALLBACK_SUCCESS = 0
internal const val UNIFFI_CALLBACK_ERROR = 1
internal const val UNIFFI_CALLBACK_UNEXPECTED_ERROR = 2

public abstract class FfiConverterCallbackInterface<CallbackInterface: Any>: FfiConverter<CallbackInterface, Long> {
    internal val handleMap = UniffiHandleMap<CallbackInterface>()

    internal fun drop(handle: Long) {
        handleMap.remove(handle)
    }

    override fun lift(value: Long): CallbackInterface {
        return handleMap.get(value)
    }

    override fun read(buf: ByteBuffer): CallbackInterface = lift(buf.getLong())

    override fun lower(value: CallbackInterface): Long = handleMap.insert(value)

    override fun allocationSize(value: CallbackInterface): ULong = 8UL

    override fun write(value: CallbackInterface, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}
// The cleaner interface for Object finalization code to run.
// This is the entry point to any implementation that we're using.
//
// The cleaner registers disposables and returns cleanables, so now we are
// defining a `UniffiCleaner` with a `UniffiClenaer.Cleanable` to abstract the
// different implementations available at compile time.
public interface UniffiCleaner {
    public interface Cleanable {
        public fun clean()
    }

    public fun register(resource: Any, disposable: Disposable): UniffiCleaner.Cleanable

    public companion object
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


public object FfiConverterUShort: FfiConverter<UShort, Short> {
    override fun lift(value: Short): UShort {
        return value.toUShort()
    }

    override fun read(buf: ByteBuffer): UShort {
        return lift(buf.getShort())
    }

    override fun lower(value: UShort): Short {
        return value.toShort()
    }

    override fun allocationSize(value: UShort): ULong = 2UL

    override fun write(value: UShort, buf: ByteBuffer) {
        buf.putShort(value.toShort())
    }
}


public object FfiConverterUInt: FfiConverter<UInt, Int> {
    override fun lift(value: Int): UInt {
        return value.toUInt()
    }

    override fun read(buf: ByteBuffer): UInt {
        return lift(buf.getInt())
    }

    override fun lower(value: UInt): Int {
        return value.toInt()
    }

    override fun allocationSize(value: UInt): ULong = 4UL

    override fun write(value: UInt, buf: ByteBuffer) {
        buf.putInt(value.toInt())
    }
}


public object FfiConverterULong: FfiConverter<ULong, Long> {
    override fun lift(value: Long): ULong {
        return value.toULong()
    }

    override fun read(buf: ByteBuffer): ULong {
        return lift(buf.getLong())
    }

    override fun lower(value: ULong): Long {
        return value.toLong()
    }

    override fun allocationSize(value: ULong): ULong = 8UL

    override fun write(value: ULong, buf: ByteBuffer) {
        buf.putLong(value.toLong())
    }
}


public object FfiConverterBoolean: FfiConverter<Boolean, Byte> {
    override fun lift(value: Byte): Boolean {
        return value.toInt() != 0
    }

    override fun read(buf: ByteBuffer): Boolean {
        return lift(buf.get())
    }

    override fun lower(value: Boolean): Byte {
        return if (value) 1.toByte() else 0.toByte()
    }

    override fun allocationSize(value: Boolean): ULong = 1UL

    override fun write(value: Boolean, buf: ByteBuffer) {
        buf.put(lower(value))
    }
}


public object FfiConverterString: FfiConverter<String, RustBufferByValue> {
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
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        return RustBufferHelper.allocValue(encoded.size.toULong()).apply {
            asByteBuffer()!!.put(encoded)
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
        // TODO: prevent allocating a new byte array here
        val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
        buf.putInt(encoded.size)
        buf.put(encoded)
    }
}


public object FfiConverterByteArray: FfiConverterRustBuffer<ByteArray> {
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



public actual open class Perseverus: Disposable, PerseverusInterface {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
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
                    UniffiLib.uniffi_perseverus_sdk_fn_free_perseverus(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_perseverus_sdk_fn_clone_perseverus(pointer!!, status)
        }!!
    }

    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    public actual override fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan) {
        callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    FfiConverterTypePlan.lower(`plan`),
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Async [`Perseverus::add_purchase`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `addPurchaseAsync`(`purchaseId`: kotlin.String, `plan`: Plan) {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_add_purchase_async(
                    thisPtr,
                    FfiConverterString.lower(`purchaseId`),
                    FfiConverterTypePlan.lower(`plan`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_void(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_void(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_void(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_void(future) },
            // lift function
            { Unit },
            
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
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
    public actual override fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult {
        return FfiConverterTypeAnalysisResult.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(
                    it,
                    FfiConverterSequenceTypeInputRef.lower(`inputs`),
                    FfiConverterTypeAnalyzeOptions.lower(`options`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::analyze_inputs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `analyzeInputsAsync`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs_async(
                    thisPtr,
                    FfiConverterSequenceTypeInputRef.lower(`inputs`),
                    FfiConverterTypeAnalyzeOptions.lower(`options`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterTypeAnalysisResult.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    public actual override fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase {
        return FfiConverterTypePurchase.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(
                    it,
                    FfiConverterTypePayMethod.lower(`method`),
                    FfiConverterTypePlan.lower(`plan`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::buy_tokens`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `buyTokensAsync`(`method`: PayMethod, `plan`: Plan): Purchase {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens_async(
                    thisPtr,
                    FfiConverterTypePayMethod.lower(`method`),
                    FfiConverterTypePlan.lower(`plan`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterTypePurchase.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    public actual override fun `currentMonth`(): kotlin.UInt {
        return FfiConverterUInt.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_current_month(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::current_month`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `currentMonthAsync`(): kotlin.UInt {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_current_month_async(
                    thisPtr,
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_u32(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_u32(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_u32(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_u32(future) },
            // lift function
            { FfiConverterUInt.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    public actual override fun `forgetCachedGrades`() {
        callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(
                    it,
                    uniffiRustCallStatus,
                )
            }
        }
    }

    /**
     * Async [`Perseverus::forget_cached_grades`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `forgetCachedGradesAsync`() {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades_async(
                    thisPtr,
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_void(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_void(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_void(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_void(future) },
            // lift function
            { Unit },
            
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    public actual override fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo {
        return FfiConverterTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_import_pack(
                    it,
                    FfiConverterByteArray.lower(`blob`),
                    FfiConverterString.lower(`method`),
                    FfiConverterOptionalSequenceBoolean.lower(`spent`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::import_pack`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `importPackAsync`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_import_pack_async(
                    thisPtr,
                    FfiConverterByteArray.lower(`blob`),
                    FfiConverterString.lower(`method`),
                    FfiConverterOptionalSequenceBoolean.lower(`spent`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterTypePackInfo.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    @Throws(PerseverusException::class)
    public actual override fun `listPacks`(): List<PackInfo> {
        return FfiConverterSequenceTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_list_packs(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::list_packs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `listPacksAsync`(): List<PackInfo> {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_list_packs_async(
                    thisPtr,
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterSequenceTypePackInfo.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    public actual override fun `pendingPurchases`(): List<kotlin.String> {
        return FfiConverterSequenceString.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::pending_purchases`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `pendingPurchasesAsync`(): List<kotlin.String> {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases_async(
                    thisPtr,
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterSequenceString.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    public actual override fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState {
        return FfiConverterTypePurchaseState.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::purchase_status`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `purchaseStatusAsync`(`purchaseId`: kotlin.String): PurchaseState {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_purchase_status_async(
                    thisPtr,
                    FfiConverterString.lower(`purchaseId`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterTypePurchaseState.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    public actual override fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo> {
        return FfiConverterSequenceTypePackInfo.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_redeem(
                    it,
                    FfiConverterString.lower(`purchaseId`),
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::redeem`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `redeemAsync`(`purchaseId`: kotlin.String): List<PackInfo> {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_redeem_async(
                    thisPtr,
                    FfiConverterString.lower(`purchaseId`),
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
            // lift function
            { FfiConverterSequenceTypePackInfo.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }

    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    public actual override fun `serverPubkey`(): kotlin.String {
        return FfiConverterString.lift(callWithPointer {
            uniffiRustCall { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(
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
    public actual override fun `tokenBalance`(): kotlin.UInt {
        return FfiConverterUInt.lift(callWithPointer {
            uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_token_balance(
                    it,
                    uniffiRustCallStatus,
                )
            }
        })
    }

    /**
     * Async [`Perseverus::token_balance`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public actual override suspend fun `tokenBalanceAsync`(): kotlin.UInt {
        return uniffiRustCallAsync(
            callWithPointer { thisPtr ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverus_token_balance_async(
                    thisPtr,
                )
            },
            { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_u32(future, callback, continuation) },
            { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_u32(future, continuation) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_u32(future) },
            { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_u32(future) },
            // lift function
            { FfiConverterUInt.lift(it) },
            // Error FFI converter
            PerseverusExceptionErrorHandler,
        )
    }


    
    public actual companion object {
        
        /**
         * Configure transport, open local storage and fetch (and optionally pin)
         * the server's OPRF public key.
         */
        @Throws(PerseverusException::class)
        public actual fun `connect`(`config`: Config): Perseverus {
            return FfiConverterTypePerseverus.lift(uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_constructor_perseverus_connect(
                    FfiConverterTypeConfig.lower(`config`),
                    uniffiRustCallStatus,
                )
            }!!)
        }

        
    }
    
}





public object FfiConverterTypePerseverus: FfiConverter<Perseverus, Pointer> {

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

    override fun allocationSize(value: Perseverus): ULong = 8UL

    override fun write(value: Perseverus, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
    }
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
public actual open class PerseverusTransportImpl: Disposable, PerseverusTransport {

    public constructor(pointer: Pointer) {
        this.pointer = pointer
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiPointerDestroyer(pointer))
    }

    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    public actual constructor(noPointer: NoPointer) {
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
                    UniffiLib.uniffi_perseverus_sdk_fn_free_perseverustransport(ptr, status)
                }
            }
        }
    }

    public fun uniffiClonePointer(): Pointer {
        return uniffiRustCall { status ->
            UniffiLib.uniffi_perseverus_sdk_fn_clone_perseverustransport(pointer!!, status)
        }!!
    }

    
    @Throws(TransportException::class)
    public actual override fun `send`(`request`: TransportRequest): TransportResponse {
        return FfiConverterTypeTransportResponse.lift(callWithPointer {
            uniffiRustCallWithError(TransportExceptionErrorHandler) { uniffiRustCallStatus ->
                UniffiLib.uniffi_perseverus_sdk_fn_method_perseverustransport_send(
                    it,
                    FfiConverterTypeTransportRequest.lower(`request`),
                    uniffiRustCallStatus,
                )
            }
        })
    }


    
    
    public actual companion object
    
}





public object FfiConverterTypePerseverusTransport: FfiConverter<PerseverusTransport, Pointer> {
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

    override fun allocationSize(value: PerseverusTransport): ULong = 8UL

    override fun write(value: PerseverusTransport, buf: ByteBuffer) {
        // The Rust code always expects pointers written as 8 bytes,
        // and will fail to compile if they don't fit.
        buf.putLong(lower(value).toLong())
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




public object FfiConverterTypeAnalysisResult: FfiConverterRustBuffer<AnalysisResult> {
    override fun read(buf: ByteBuffer): AnalysisResult {
        return AnalysisResult(
            FfiConverterSequenceTypePrivacyReport.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterULong.read(buf),
        )
    }

    override fun allocationSize(value: AnalysisResult): ULong = (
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




public object FfiConverterTypeAnalyzeOptions: FfiConverterRustBuffer<AnalyzeOptions> {
    override fun read(buf: ByteBuffer): AnalyzeOptions {
        return AnalyzeOptions(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: AnalyzeOptions): ULong = (
            FfiConverterUInt.allocationSize(value.`decoysPerInput`) +
            FfiConverterUInt.allocationSize(value.`chainTip`)
    )

    override fun write(value: AnalyzeOptions, buf: ByteBuffer) {
        FfiConverterUInt.write(value.`decoysPerInput`, buf)
        FfiConverterUInt.write(value.`chainTip`, buf)
    }
}




public object FfiConverterTypeCircuitExits: FfiConverterRustBuffer<CircuitExits> {
    override fun read(buf: ByteBuffer): CircuitExits {
        return CircuitExits(
            FfiConverterString.read(buf),
            FfiConverterSequenceString.read(buf),
        )
    }

    override fun allocationSize(value: CircuitExits): ULong = (
            FfiConverterString.allocationSize(value.`circuit`) +
            FfiConverterSequenceString.allocationSize(value.`exits`)
    )

    override fun write(value: CircuitExits, buf: ByteBuffer) {
        FfiConverterString.write(value.`circuit`, buf)
        FfiConverterSequenceString.write(value.`exits`, buf)
    }
}




public object FfiConverterTypeConfig: FfiConverterRustBuffer<Config> {
    override fun read(buf: ByteBuffer): Config {
        return Config(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeTransport.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: Config): ULong = (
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




public object FfiConverterTypeFinding: FfiConverterRustBuffer<Finding> {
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

    override fun allocationSize(value: Finding): ULong = (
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




public object FfiConverterTypeHeader: FfiConverterRustBuffer<Header> {
    override fun read(buf: ByteBuffer): Header {
        return Header(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: Header): ULong = (
            FfiConverterString.allocationSize(value.`name`) +
            FfiConverterString.allocationSize(value.`value`)
    )

    override fun write(value: Header, buf: ByteBuffer) {
        FfiConverterString.write(value.`name`, buf)
        FfiConverterString.write(value.`value`, buf)
    }
}




public object FfiConverterTypeInputRef: FfiConverterRustBuffer<InputRef> {
    override fun read(buf: ByteBuffer): InputRef {
        return InputRef(
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterOptionalULong.read(buf),
        )
    }

    override fun allocationSize(value: InputRef): ULong = (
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




public object FfiConverterTypePackInfo: FfiConverterRustBuffer<PackInfo> {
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

    override fun allocationSize(value: PackInfo): ULong = (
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




public object FfiConverterTypePrivacyReport: FfiConverterRustBuffer<PrivacyReport> {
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

    override fun allocationSize(value: PrivacyReport): ULong = (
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




public object FfiConverterTypePurchase: FfiConverterRustBuffer<Purchase> {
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

    override fun allocationSize(value: Purchase): ULong = (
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




public object FfiConverterTypeRecommendation: FfiConverterRustBuffer<Recommendation> {
    override fun read(buf: ByteBuffer): Recommendation {
        return Recommendation(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: Recommendation): ULong = (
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




public object FfiConverterTypeReportError: FfiConverterRustBuffer<ReportError> {
    override fun read(buf: ByteBuffer): ReportError {
        return ReportError(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: ReportError): ULong = (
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




public object FfiConverterTypeSeverityCounts: FfiConverterRustBuffer<SeverityCounts> {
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

    override fun allocationSize(value: SeverityCounts): ULong = (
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




public object FfiConverterTypeTransportCheck: FfiConverterRustBuffer<TransportCheck> {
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

    override fun allocationSize(value: TransportCheck): ULong = (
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




public object FfiConverterTypeTransportRequest: FfiConverterRustBuffer<TransportRequest> {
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

    override fun allocationSize(value: TransportRequest): ULong = (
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




public object FfiConverterTypeTransportResponse: FfiConverterRustBuffer<TransportResponse> {
    override fun read(buf: ByteBuffer): TransportResponse {
        return TransportResponse(
            FfiConverterUShort.read(buf),
            FfiConverterSequenceTypeHeader.read(buf),
            FfiConverterByteArray.read(buf),
        )
    }

    override fun allocationSize(value: TransportResponse): ULong = (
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





public object FfiConverterTypePayMethod: FfiConverterRustBuffer<PayMethod> {
    override fun read(buf: ByteBuffer): PayMethod = try {
        PayMethod.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PayMethod): ULong = 4UL

    override fun write(value: PayMethod, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




public object PerseverusExceptionErrorHandler : UniffiRustCallStatusErrorHandler<PerseverusException> {
    override fun lift(errorBuf: RustBufferByValue): PerseverusException = FfiConverterTypePerseverusError.lift(errorBuf)
}

public object FfiConverterTypePerseverusError : FfiConverterRustBuffer<PerseverusException> {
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





public object FfiConverterTypePlan: FfiConverterRustBuffer<Plan> {
    override fun read(buf: ByteBuffer): Plan = try {
        Plan.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Plan): ULong = 4UL

    override fun write(value: Plan, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypePurchaseState: FfiConverterRustBuffer<PurchaseState> {
    override fun read(buf: ByteBuffer): PurchaseState = try {
        PurchaseState.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PurchaseState): ULong = 4UL

    override fun write(value: PurchaseState, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeReportStatus: FfiConverterRustBuffer<ReportStatus> {
    override fun read(buf: ByteBuffer): ReportStatus = try {
        ReportStatus.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ReportStatus): ULong = 4UL

    override fun write(value: ReportStatus, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeSeverity: FfiConverterRustBuffer<Severity> {
    override fun read(buf: ByteBuffer): Severity = try {
        Severity.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: Severity): ULong = 4UL

    override fun write(value: Severity, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}





public object FfiConverterTypeTransport : FfiConverterRustBuffer<Transport>{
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

    override fun allocationSize(value: Transport): ULong = when(value) {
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




public object TransportExceptionErrorHandler : UniffiRustCallStatusErrorHandler<TransportException> {
    override fun lift(errorBuf: RustBufferByValue): TransportException = FfiConverterTypeTransportError.lift(errorBuf)
}

public object FfiConverterTypeTransportError : FfiConverterRustBuffer<TransportException> {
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





public object FfiConverterTypeTransportVerdict: FfiConverterRustBuffer<TransportVerdict> {
    override fun read(buf: ByteBuffer): TransportVerdict = try {
        TransportVerdict.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: TransportVerdict): ULong = 4UL

    override fun write(value: TransportVerdict, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}




public object FfiConverterOptionalUInt: FfiConverterRustBuffer<kotlin.UInt?> {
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




public object FfiConverterOptionalULong: FfiConverterRustBuffer<kotlin.ULong?> {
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




public object FfiConverterOptionalString: FfiConverterRustBuffer<kotlin.String?> {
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




public object FfiConverterOptionalTypeRecommendation: FfiConverterRustBuffer<Recommendation?> {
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




public object FfiConverterOptionalTypeReportError: FfiConverterRustBuffer<ReportError?> {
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




public object FfiConverterOptionalSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>?> {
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




public object FfiConverterSequenceBoolean: FfiConverterRustBuffer<List<kotlin.Boolean>> {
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




public object FfiConverterSequenceString: FfiConverterRustBuffer<List<kotlin.String>> {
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




public object FfiConverterSequenceTypeCircuitExits: FfiConverterRustBuffer<List<CircuitExits>> {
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




public object FfiConverterSequenceTypeFinding: FfiConverterRustBuffer<List<Finding>> {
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




public object FfiConverterSequenceTypeHeader: FfiConverterRustBuffer<List<Header>> {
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




public object FfiConverterSequenceTypeInputRef: FfiConverterRustBuffer<List<InputRef>> {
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




public object FfiConverterSequenceTypePackInfo: FfiConverterRustBuffer<List<PackInfo>> {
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




public object FfiConverterSequenceTypePrivacyReport: FfiConverterRustBuffer<List<PrivacyReport>> {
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
 * choice). Up to 8 tags are checked at once, each on its own thread, so
 * `transport.send` is called from several threads at the same time. With 8
 * tags it takes about as long as building one circuit and making two
 * requests over it. Blocking; `check_transport_async` is the async version.
 */
@Throws(PerseverusException::class)
public actual fun `checkTransport`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck {
    return FfiConverterTypeTransportCheck.lift(uniffiRustCallWithError(PerseverusExceptionErrorHandler) { uniffiRustCallStatus ->
        UniffiLib.uniffi_perseverus_sdk_fn_func_check_transport(
            FfiConverterString.lower(`endpoint`),
            FfiConverterTypePerseverusTransport.lower(`transport`),
            FfiConverterUInt.lower(`circuits`),
            uniffiRustCallStatus,
        )
    })
}

/**
 * Async [`crate::check_transport`].
 */
@Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
public actual suspend fun `checkTransportAsync`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck {
    return uniffiRustCallAsync(
        UniffiLib.uniffi_perseverus_sdk_fn_func_check_transport_async(
            FfiConverterString.lower(`endpoint`),
            FfiConverterTypePerseverusTransport.lower(`transport`),
            FfiConverterUInt.lower(`circuits`),
        ),
        { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_rust_buffer(future, callback, continuation) },
        { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_rust_buffer(future, continuation) },
        { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_rust_buffer(future) },
        { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_rust_buffer(future) },
        // lift function
        { FfiConverterTypeTransportCheck.lift(it) },
        // Error FFI converter
        PerseverusExceptionErrorHandler,
    )
}

/**
 * Async [`Perseverus::connect`].
 */
@Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
public actual suspend fun `connectAsync`(`config`: Config): Perseverus {
    return uniffiRustCallAsync(
        UniffiLib.uniffi_perseverus_sdk_fn_func_connect_async(
            FfiConverterTypeConfig.lower(`config`),
        ),
        { future, callback, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_poll_pointer(future, callback, continuation) },
        { future, continuation -> UniffiLib.ffi_perseverus_sdk_rust_future_complete_pointer(future, continuation) },
        { future -> UniffiLib.ffi_perseverus_sdk_rust_future_free_pointer(future) },
        { future -> UniffiLib.ffi_perseverus_sdk_rust_future_cancel_pointer(future) },
        // lift function
        { FfiConverterTypePerseverus.lift(it!!) },
        // Error FFI converter
        PerseverusExceptionErrorHandler,
    )
}

/**
 * The fewest decoys per input `analyze_inputs` accepts (8 is recommended).
 */
public actual fun `minDecoysPerInput`(): kotlin.UInt {
    return FfiConverterUInt.lift(uniffiRustCall { uniffiRustCallStatus ->
        UniffiLib.uniffi_perseverus_sdk_fn_func_min_decoys_per_input(
            uniffiRustCallStatus,
        )
    })
}


// Async support

internal const val UNIFFI_RUST_FUTURE_POLL_READY = 0.toByte()
internal const val UNIFFI_RUST_FUTURE_POLL_MAYBE_READY = 1.toByte()

internal val uniffiContinuationHandleMap = UniffiHandleMap<CancellableContinuation<Byte>>()

// FFI type for Rust future continuations
internal suspend fun<T, F, E: kotlin.Exception> uniffiRustCallAsync(
    rustFuture: Long,
    pollFunc: (Long, UniffiRustFutureContinuationCallback, Long) -> Unit,
    completeFunc: (Long, UniffiRustCallStatus) -> F,
    freeFunc: (Long) -> Unit,
    cancelFunc: (Long) -> Unit,
    liftFunc: (F) -> T,
    errorHandler: UniffiRustCallStatusErrorHandler<E>
): T {
    return withContext(Dispatchers.IO) {
        try {
            do {
                val pollResult = suspendCancellableCoroutine<Byte> { continuation ->
                    val handle = uniffiContinuationHandleMap.insert(continuation)
                    continuation.invokeOnCancellation {
                        cancelFunc(rustFuture)
                    }
                    pollFunc(
                        rustFuture,
                        uniffiRustFutureContinuationCallbackCallback,
                        handle
                    )
                }
            } while (pollResult != UNIFFI_RUST_FUTURE_POLL_READY);

            return@withContext liftFunc(
                uniffiRustCallWithError(errorHandler) { status -> completeFunc(rustFuture, status) }
            )
        } finally {
            freeFunc(rustFuture)
        }
    }
}

internal object uniffiRustFutureContinuationCallbackCallback: UniffiRustFutureContinuationCallback {
    override fun callback(data: Long, pollResult: Byte) {
        uniffiContinuationHandleMap.remove(data).resume(pollResult)
    }
}