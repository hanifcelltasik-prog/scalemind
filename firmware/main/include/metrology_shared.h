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
    CMD_ACK_SET_LOADCELL,
} metrology_cmd_kind_t;

typedef enum {
    CMD_ERR_NONE = 0,
    CMD_ERR_HX711_NO_SIGNAL,
    CMD_ERR_UNSTABLE_LOAD,
    CMD_ERR_LOW_ADC_DELTA,
    CMD_ERR_PROBE_DISCONNECTED,
    CMD_ERR_NVS_FAIL,
    CMD_ERR_INVALID_ARG,
    CMD_ERR_BUSY,
    CMD_ERR_SCALE_OUT_OF_RANGE,
    CMD_ERR_OVERLOAD,
} metrology_cmd_err_t;

typedef struct {
    // Primary telemetry
    float weight_g;
    int32_t raw_adc;
    int32_t zero_offset;
    uint8_t stable;
    uint64_t timestamp_ms;
    bool calibrated;
    bool hx711_ok;
    float scale_factor;
    float temp_offset_c;

    // v1.2 calibration / NVS / loadcell diagnostics
    uint32_t cal_flags;
    uint32_t cal_count;
    uint8_t nvs_status;
    uint8_t loadcell_type;
    uint8_t filter_preset;
    bool saturated;
    bool overload;
    bool azt_active;

    float capacity_g;
    float readability_g;
    float azt_band_g;
    float zero_deadband_g;
    float thermal_drift_coeff;
    float temp_cal_ref;
    float overload_pct;
    float rated_mv_per_v;
    float ref_mass_g;

    float sps_hz;
    float noise_rms_g;
    int32_t p2p_adc;
} metrology_snapshot_t;

// Staging buffer for SET_LOADCELL command (Core 0 -> Core 1), guarded by cmd_set_loadcell flag
typedef struct {
    uint8_t loadcell_type;
    uint8_t filter_preset;
    bool use_preset_defaults;
    bool has_filter_preset;
    bool has_readability;
    bool has_azt;
    bool has_deadband;
    bool has_k_temp;
    bool has_overload_pct;
    bool has_mv_per_v;
    float capacity_g;
    float readability_g;
    float azt_band_g;
    float zero_deadband_g;
    float thermal_drift_coeff;
    float overload_pct;
    float rated_mv_per_v;
} loadcell_cmd_cfg_t;

typedef struct {
    // Double-buffered seqlock snapshot written by Core 1 (APP_CPU), read by Core 0 (PRO_CPU)
    metrology_snapshot_t slots[2];
    atomic_uint_fast32_t active_idx;
    atomic_uint_fast32_t seq;

    // Thermal data written by Core 0 RMT task, read by Core 1 DSP & Core 0 serializer
    atomic_bool temp_available;
    atomic_int_least32_t temp_millic; // smoothed DS18B20 temperature * 1000

    // v1.1 software-only LED override flag (GPIO 15 TEMP LED driven by AI Agent LED_PULSE)
    atomic_bool led_temp_override;

    // v1.3 physical button event mailbox (Core 0 button_c0 -> Core 0 bt_tx_c0)
    // 0=none, 1=SHORT (PTT), 2=DOUBLE (TARE), 3=LONG
    atomic_uint_fast8_t pending_btn_event;
    atomic_uint_fast8_t btn_led_pattern; // 0=none, 1=short blink, 2=double blink, 3=long blink
    atomic_uint_fast32_t btn_led_start_ms;

    // Lock-free command mailbox (Core 0 -> Core 1)
    atomic_bool cmd_tare;
    atomic_bool cmd_cal_zero;
    atomic_bool cmd_cal;
    atomic_int_least32_t cal_target_centig; // grams * 100
    atomic_bool cmd_cal_temp;
    atomic_int_least32_t cal_temp_centic;   // deg C * 100
    atomic_bool cmd_factory_reset;
    atomic_bool cmd_set_loadcell;
    loadcell_cmd_cfg_t pending_lc_cfg;      // written before cmd_set_loadcell=true (release)
    atomic_bool cal_burst_active;           // true while Core 1 collects calibration burst

    // Synchronous command result (Core 1 -> Core 0)
    atomic_bool last_cmd_done;
    atomic_bool last_cmd_ok;
    atomic_int_least32_t last_cmd_kind;
    atomic_int_least32_t last_cmd_err;
    atomic_int_least64_t last_cal_scale_micro;  // scale_factor * 1,000,000 (no float32/int32 overflow)
    atomic_int_least32_t last_cal_zero_val;
    atomic_int_least32_t last_cal_toff_centic;  // temp_offset_c * 100
    atomic_uint_fast32_t last_cal_flags;
    atomic_uint_fast32_t last_cal_count;
    atomic_uint_fast8_t last_nvs_status;
} metrology_shared_t;

extern metrology_shared_t g_metrology_shared;

static inline void metrology_shared_init(void) {
    atomic_init(&g_metrology_shared.active_idx, 0);
    atomic_init(&g_metrology_shared.seq, 0);
    atomic_init(&g_metrology_shared.temp_available, false);
    atomic_init(&g_metrology_shared.temp_millic, 25000);
    atomic_init(&g_metrology_shared.led_temp_override, false);
    atomic_init(&g_metrology_shared.pending_btn_event, 0);
    atomic_init(&g_metrology_shared.btn_led_pattern, 0);
    atomic_init(&g_metrology_shared.btn_led_start_ms, 0);
    atomic_init(&g_metrology_shared.cmd_tare, false);
    atomic_init(&g_metrology_shared.cmd_cal_zero, false);
    atomic_init(&g_metrology_shared.cmd_cal, false);
    atomic_init(&g_metrology_shared.cal_target_centig, 0);
    atomic_init(&g_metrology_shared.cmd_cal_temp, false);
    atomic_init(&g_metrology_shared.cal_temp_centic, 0);
    atomic_init(&g_metrology_shared.cmd_factory_reset, false);
    atomic_init(&g_metrology_shared.cmd_set_loadcell, false);
    atomic_init(&g_metrology_shared.cal_burst_active, false);
    atomic_init(&g_metrology_shared.last_cmd_done, false);
    atomic_init(&g_metrology_shared.last_cmd_ok, false);
    atomic_init(&g_metrology_shared.last_cmd_kind, CMD_ACK_NONE);
    atomic_init(&g_metrology_shared.last_cmd_err, CMD_ERR_NONE);
    atomic_init(&g_metrology_shared.last_cal_scale_micro, 420000000LL);
    atomic_init(&g_metrology_shared.last_cal_zero_val, 0);
    atomic_init(&g_metrology_shared.last_cal_toff_centic, 0);
    atomic_init(&g_metrology_shared.last_cal_flags, 0);
    atomic_init(&g_metrology_shared.last_cal_count, 0);
    atomic_init(&g_metrology_shared.last_nvs_status, 0);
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
