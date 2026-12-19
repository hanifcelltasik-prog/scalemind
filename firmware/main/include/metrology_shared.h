#pragma once

#include <stdbool.h>
#include <stdint.h>
#include <stdatomic.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    CMD_ACK_NONE = 0,
    CMD_ACK_TARE,
    CMD_ACK_CAL_ZERO,
    CMD_ACK_CAL_SPAN,
    CMD_ACK_CAL_TEMP,
    CMD_ACK_FACTORY_RESET,
} metrology_cmd_kind_t;

typedef enum {
    CMD_ERR_NONE = 0,
    CMD_ERR_HX711_NO_SIGNAL,
    CMD_ERR_UNSTABLE_LOAD,
    CMD_ERR_LOW_ADC_DELTA,
    CMD_ERR_PROBE_DISCONNECTED,
    CMD_ERR_NVS_FAIL,
    CMD_ERR_INVALID_ARG,
} metrology_cmd_err_t;

typedef struct {
    float weight_g;
    int32_t raw_adc;
    int32_t zero_offset;
    uint8_t stable;
    uint64_t timestamp_ms;
    bool calibrated;
    bool hx711_ok;
    float scale_factor;
    float temp_offset_c;
} metrology_snapshot_t;

typedef struct {
    // Double-buffered seqlock snapshot written by Core 1 (APP_CPU), read by Core 0 (PRO_CPU)
    metrology_snapshot_t slots[2];
    atomic_uint_fast32_t active_idx;
    atomic_uint_fast32_t seq;

    // Thermal data written by Core 0 RMT task, read by Core 1 DSP & Core 0 serializer
    atomic_bool temp_available;
    atomic_int_least32_t temp_millic; // raw DS18B20 temperature * 1000

    // v1.1 software-only LED override flag (GPIO 15 TEMP LED driven by AI Agent LED_PULSE)
    atomic_bool led_temp_override;

    // Lock-free command mailbox (Core 0 -> Core 1)
    atomic_bool cmd_tare;
    atomic_bool cmd_cal_zero;
    atomic_bool cmd_cal;
    atomic_int_least32_t cal_target_centig; // grams * 100
    atomic_bool cmd_cal_temp;
    atomic_int_least32_t cal_temp_centic;   // deg C * 100
    atomic_bool cmd_factory_reset;

    // Synchronous command result (Core 1 -> Core 0)
    atomic_bool last_cmd_done;
    atomic_bool last_cmd_ok;
    atomic_int_least32_t last_cmd_kind;
    atomic_int_least32_t last_cmd_err;
    atomic_int_least32_t last_cal_scale_milli;  // scale_factor * 1000
    atomic_int_least32_t last_cal_zero_val;
    atomic_int_least32_t last_cal_toff_centic;  // temp_offset_c * 100
} metrology_shared_t;

extern metrology_shared_t g_metrology_shared;

static inline void metrology_shared_init(void) {
    atomic_init(&g_metrology_shared.active_idx, 0);
    atomic_init(&g_metrology_shared.seq, 0);
    atomic_init(&g_metrology_shared.temp_available, false);
    atomic_init(&g_metrology_shared.temp_millic, 25000);
    atomic_init(&g_metrology_shared.led_temp_override, false);
    atomic_init(&g_metrology_shared.cmd_tare, false);
    atomic_init(&g_metrology_shared.cmd_cal_zero, false);
    atomic_init(&g_metrology_shared.cmd_cal, false);
    atomic_init(&g_metrology_shared.cal_target_centig, 0);
    atomic_init(&g_metrology_shared.cmd_cal_temp, false);
    atomic_init(&g_metrology_shared.cal_temp_centic, 0);
    atomic_init(&g_metrology_shared.cmd_factory_reset, false);
    atomic_init(&g_metrology_shared.last_cmd_done, false);
    atomic_init(&g_metrology_shared.last_cmd_ok, false);
    atomic_init(&g_metrology_shared.last_cmd_kind, CMD_ACK_NONE);
    atomic_init(&g_metrology_shared.last_cmd_err, CMD_ERR_NONE);
    atomic_init(&g_metrology_shared.last_cal_scale_milli, 420000);
    atomic_init(&g_metrology_shared.last_cal_zero_val, 0);
    atomic_init(&g_metrology_shared.last_cal_toff_centic, 0);
}

static inline void metrology_publish_snapshot(const metrology_snapshot_t *snap) {
    uint32_t seq = atomic_load_explicit(&g_metrology_shared.seq, memory_order_relaxed);
    atomic_store_explicit(&g_metrology_shared.seq, seq + 1U, memory_order_release);
    atomic_thread_fence(memory_order_acq_rel);
    uint32_t next_idx = atomic_load_explicit(&g_metrology_shared.active_idx, memory_order_relaxed) ^ 1U;
    g_metrology_shared.slots[next_idx] = *snap;
    atomic_thread_fence(memory_order_release);
    atomic_store_explicit(&g_metrology_shared.active_idx, next_idx, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.seq, seq + 2U, memory_order_release);
}

static inline void metrology_read_snapshot(metrology_snapshot_t *out) {
    uint32_t s1 = 0;
    uint32_t s2 = 1;
    do {
        s1 = atomic_load_explicit(&g_metrology_shared.seq, memory_order_acquire);
        if (s1 & 1U) {
            s2 = s1 ^ 1U;
            continue;
        }
        uint32_t idx = atomic_load_explicit(&g_metrology_shared.active_idx, memory_order_acquire) & 1U;
        atomic_thread_fence(memory_order_acquire);
        *out = g_metrology_shared.slots[idx];
        atomic_thread_fence(memory_order_acquire);
        s2 = atomic_load_explicit(&g_metrology_shared.seq, memory_order_acquire);
    } while (s1 != s2);
}

#ifdef __cplusplus
}
#endif
