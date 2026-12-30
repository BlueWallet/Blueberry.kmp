#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>


typedef struct RustBuffer
{
    int64_t capacity;
    int64_t len;
    uint8_t *_Nullable data;
} RustBuffer;

typedef struct ForeignBytes
{
    int32_t len;
    const uint8_t *_Nullable data;
} ForeignBytes;

typedef struct UniffiRustCallStatus {
  int8_t code;
  RustBuffer errorBuf;
} UniffiRustCallStatus;

// Public interface members begin here.


// Contains loading, initialization code,
// and the FFI Function declarations.

typedef void (*UniffiRustFutureContinuationCallback)(int64_t, int8_t
    );

typedef void (*UniffiForeignFutureFree)(int64_t
    );

typedef void (*UniffiCallbackInterfaceFree)(int64_t
    );

typedef struct UniffiForeignFuture {
    int64_t handle;
    UniffiForeignFutureFree free;
} UniffiForeignFuture;

typedef struct UniffiForeignFutureStructU8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU8;

typedef void (*UniffiForeignFutureCompleteU8)(int64_t, UniffiForeignFutureStructU8
    );

typedef struct UniffiForeignFutureStructI8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI8;

typedef void (*UniffiForeignFutureCompleteI8)(int64_t, UniffiForeignFutureStructI8
    );

typedef struct UniffiForeignFutureStructU16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU16;

typedef void (*UniffiForeignFutureCompleteU16)(int64_t, UniffiForeignFutureStructU16
    );

typedef struct UniffiForeignFutureStructI16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI16;

typedef void (*UniffiForeignFutureCompleteI16)(int64_t, UniffiForeignFutureStructI16
    );

typedef struct UniffiForeignFutureStructU32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU32;

typedef void (*UniffiForeignFutureCompleteU32)(int64_t, UniffiForeignFutureStructU32
    );

typedef struct UniffiForeignFutureStructI32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI32;

typedef void (*UniffiForeignFutureCompleteI32)(int64_t, UniffiForeignFutureStructI32
    );

typedef struct UniffiForeignFutureStructU64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU64;

typedef void (*UniffiForeignFutureCompleteU64)(int64_t, UniffiForeignFutureStructU64
    );

typedef struct UniffiForeignFutureStructI64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI64;

typedef void (*UniffiForeignFutureCompleteI64)(int64_t, UniffiForeignFutureStructI64
    );

typedef struct UniffiForeignFutureStructF32 {
    float returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF32;

typedef void (*UniffiForeignFutureCompleteF32)(int64_t, UniffiForeignFutureStructF32
    );

typedef struct UniffiForeignFutureStructF64 {
    double returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF64;

typedef void (*UniffiForeignFutureCompleteF64)(int64_t, UniffiForeignFutureStructF64
    );

typedef struct UniffiForeignFutureStructPointer {
    void * returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructPointer;

typedef void (*UniffiForeignFutureCompletePointer)(int64_t, UniffiForeignFutureStructPointer
    );

typedef struct UniffiForeignFutureStructRustBuffer {
    RustBuffer returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructRustBuffer;

typedef void (*UniffiForeignFutureCompleteRustBuffer)(int64_t, UniffiForeignFutureStructRustBuffer
    );

typedef struct UniffiForeignFutureStructVoid {
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructVoid;

typedef void (*UniffiForeignFutureCompleteVoid)(int64_t, UniffiForeignFutureStructVoid
    );

typedef void (*UniffiCallbackInterfacePerseverusTransportMethod0)(int64_t, RustBuffer, RustBuffer *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef struct UniffiVTableCallbackInterfacePerseverusTransport {
    UniffiCallbackInterfacePerseverusTransportMethod0 send;
    UniffiCallbackInterfaceFree uniffiFree;
} UniffiVTableCallbackInterfacePerseverusTransport;

void * uniffi_perseverus_sdk_fn_clone_perseverus(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_perseverus_sdk_fn_free_perseverus(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void * uniffi_perseverus_sdk_fn_constructor_perseverus_connect(RustBuffer config, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_perseverus_sdk_fn_method_perseverus_add_purchase(void * ptr, RustBuffer purchaseId, RustBuffer plan, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_add_purchase_async(void * ptr, RustBuffer purchaseId, RustBuffer plan
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs(void * ptr, RustBuffer inputs, RustBuffer options, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_analyze_inputs_async(void * ptr, RustBuffer inputs, RustBuffer options
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens(void * ptr, RustBuffer method, RustBuffer plan, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_buy_tokens_async(void * ptr, RustBuffer method, RustBuffer plan
);
int32_t uniffi_perseverus_sdk_fn_method_perseverus_current_month(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_current_month_async(void * ptr
);
void uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_forget_cached_grades_async(void * ptr
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_import_pack(void * ptr, RustBuffer blob, RustBuffer method, RustBuffer spent, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_import_pack_async(void * ptr, RustBuffer blob, RustBuffer method, RustBuffer spent
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_list_packs(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_list_packs_async(void * ptr
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_pending_purchases_async(void * ptr
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_purchase_status(void * ptr, RustBuffer purchaseId, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_purchase_status_async(void * ptr, RustBuffer purchaseId
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_redeem(void * ptr, RustBuffer purchaseId, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_redeem_async(void * ptr, RustBuffer purchaseId
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverus_server_pubkey(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int32_t uniffi_perseverus_sdk_fn_method_perseverus_token_balance(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_method_perseverus_token_balance_async(void * ptr
);
void * uniffi_perseverus_sdk_fn_clone_perseverustransport(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_perseverus_sdk_fn_free_perseverustransport(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_perseverus_sdk_fn_init_callback_vtable_perseverustransport(UniffiVTableCallbackInterfacePerseverusTransport const * vtable
);
RustBuffer uniffi_perseverus_sdk_fn_method_perseverustransport_send(void * ptr, RustBuffer request, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_perseverus_sdk_fn_func_check_transport(RustBuffer endpoint, void * transport, int32_t circuits, UniffiRustCallStatus *_Nonnull out_status
);
int64_t uniffi_perseverus_sdk_fn_func_check_transport_async(RustBuffer endpoint, void * transport, int32_t circuits
);
int64_t uniffi_perseverus_sdk_fn_func_connect_async(RustBuffer config
);
int32_t uniffi_perseverus_sdk_fn_func_min_decoys_per_input(UniffiRustCallStatus *_Nonnull out_status
    
);
RustBuffer ffi_perseverus_sdk_rustbuffer_alloc(int64_t size, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_perseverus_sdk_rustbuffer_from_bytes(ForeignBytes bytes, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rustbuffer_free(RustBuffer buf, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_perseverus_sdk_rustbuffer_reserve(RustBuffer buf, int64_t additional, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_u8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_u8(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_u8(int64_t handle
);
int8_t ffi_perseverus_sdk_rust_future_complete_u8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_i8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_i8(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_i8(int64_t handle
);
int8_t ffi_perseverus_sdk_rust_future_complete_i8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_u16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_u16(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_u16(int64_t handle
);
int16_t ffi_perseverus_sdk_rust_future_complete_u16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_i16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_i16(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_i16(int64_t handle
);
int16_t ffi_perseverus_sdk_rust_future_complete_i16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_u32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_u32(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_u32(int64_t handle
);
int32_t ffi_perseverus_sdk_rust_future_complete_u32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_i32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_i32(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_i32(int64_t handle
);
int32_t ffi_perseverus_sdk_rust_future_complete_i32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_u64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_u64(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_u64(int64_t handle
);
int64_t ffi_perseverus_sdk_rust_future_complete_u64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_i64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_i64(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_i64(int64_t handle
);
int64_t ffi_perseverus_sdk_rust_future_complete_i64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_f32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_f32(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_f32(int64_t handle
);
float ffi_perseverus_sdk_rust_future_complete_f32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_f64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_f64(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_f64(int64_t handle
);
double ffi_perseverus_sdk_rust_future_complete_f64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_pointer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_pointer(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_pointer(int64_t handle
);
void * ffi_perseverus_sdk_rust_future_complete_pointer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_rust_buffer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_rust_buffer(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_rust_buffer(int64_t handle
);
RustBuffer ffi_perseverus_sdk_rust_future_complete_rust_buffer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_perseverus_sdk_rust_future_poll_void(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_perseverus_sdk_rust_future_cancel_void(int64_t handle
);
void ffi_perseverus_sdk_rust_future_free_void(int64_t handle
);
void ffi_perseverus_sdk_rust_future_complete_void(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
int16_t uniffi_perseverus_sdk_checksum_func_check_transport(void
    
);
int16_t uniffi_perseverus_sdk_checksum_func_check_transport_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_func_connect_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_func_min_decoys_per_input(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_add_purchase_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_analyze_inputs_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_buy_tokens_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_current_month(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_current_month_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_forget_cached_grades_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_import_pack(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_import_pack_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_list_packs(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_list_packs_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_pending_purchases_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_purchase_status_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_redeem(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_redeem_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_server_pubkey(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_token_balance(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverus_token_balance_async(void
    
);
int16_t uniffi_perseverus_sdk_checksum_method_perseverustransport_send(void
    
);
int16_t uniffi_perseverus_sdk_checksum_constructor_perseverus_connect(void
    
);
int32_t ffi_perseverus_sdk_uniffi_contract_version(void
    
);