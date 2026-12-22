#include "metrology_engine.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include "board_pins.h"
#include "bsp_hx711.h"
#include "driver/gpio.h"
#include "esp_log.h"
#include "esp_task_wdt.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "metrology_shared.h"
#include "nvs_storage.h"

static const char *TAG = "metrology_engine";

#define MEDIAN_WIN_SIZE        5
#define STABILITY_WIN_10SPS    8
#define STABILITY_WIN_80SPS    24
#define STABILITY_WIN_MAX      24
#define CREEP_TAU_SECONDS      60.0
#define CAL_BURST_10SPS        24
#define CAL_BURST_80SPS        64
#define CAL_BURST_MAX          64
#define CAL_SETTLE_MAX_10SPS   60
#define CAL_SETTLE_MAX_80SPS   360
#define HX711_WAIT_MS          150
#define HX711_SIGNAL_LOSS_US   500000LL
#define HX711_RESET_AFTER_US   1500000LL
#define HX711_RESET_COOLDOWN   2000000LL
#define STARTUP_DISCARD_COUNT  4
#define AZT_DWELL_US           1500000LL

typedef enum {
    CAL_BURST_NONE = 0,
    CAL_BURST_ZERO,
    CAL_BURST_SPAN,
} cal_burst_mode_t;

typedef struct {
    // Adaptive thresholds derived from loadcell capacity & filter preset
    double stab_enter_g;
    double stab_exit_g;
    double lock_band_g;
    double spike_guard_g;
    double alpha_slow;
    double alpha_mid;
    double alpha_fast;
    double delta_low_g;
    double delta_high_g;
    double azt_rate_gs;
    double azt_max_total_g;
} dsp_profile_t;

typedef struct {
    int startup_discard_left;

    int32_t median_buf[MEDIAN_WIN_SIZE];
    int median_idx;
    int median_count;

    // Spike / Hampel confirmation guard (prevents isolated 1-tick EMI pulses from hitting EMA)
    bool spike_pending;
    double spike_candidate_g;

    // Velocity / trend detector (distinguishes zero-mean idle noise from real pours & drips)
    double prev_raw_g;
    bool has_prev_raw_g;
    int trend_count;

    int64_t prev_sample_us;
    double avg_dt_ms;

    double ema1_g;
    double ema2_g;
    bool ema_initialized;

    // Bumpless thermal transition state
    bool prev_temp_avail;
    double last_temp_comp_g;
    double temp_bias_blend_g;

    // Stability & live noise estimator
    double stability_buf[STABILITY_WIN_MAX];
    double raw_win_buf[STABILITY_WIN_MAX];
    int32_t adc_win_buf[STABILITY_WIN_MAX];
    int stability_idx;
    int stability_count;
    uint8_t stable_state;
    int stable_dwell;
    double noise_rms_g;      // honest pre-EMA raw RMS noise (grams)
    int32_t p2p_adc;

    // Display lock
    bool has_lock;
    double locked_w_g;

    // Operational tare & Auto-Zero Tracking (AZT)
    double tare_offset_g;
    double azt_offset_g;
    int64_t azt_eligible_since_us;
    bool azt_active;

    // Creep tracking
    int64_t load_start_us;
    double last_step_ref_g;
    double last_w_final;

    // Calibration trimmed-mean collector
    cal_burst_mode_t burst_mode;
    int32_t burst_buf[CAL_BURST_MAX];
    int burst_idx;
    int burst_filled;
    int burst_total_ticks;
    double burst_ref_g;
} dsp_state_t;

static void sort_int32(int32_t *arr, int count) {
    for (int i = 1; i < count; i++) {
        int32_t key = arr[i];
        int j = i - 1;
        while (j >= 0 && arr[j] > key) {
            arr[j + 1] = arr[j];
            j--;
        }
        arr[j + 1] = key;
    }
}

static int32_t compute_median_5(const int32_t *buf, int count) {
    int32_t tmp[MEDIAN_WIN_SIZE];
    for (int i = 0; i < count; i++) {
        tmp[i] = buf[i];
    }
    sort_int32(tmp, count);
    return tmp[count / 2];
}

static double clampd(double v, double lo, double hi) {
    if (v < lo) return lo;
    if (v > hi) return hi;
    return v;
}

static double smoothstep(double edge0, double edge1, double x) {
    if (edge1 <= edge0) return (x >= edge1) ? 1.0 : 0.0;
    double t = clampd((x - edge0) / (edge1 - edge0), 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

static void build_dsp_profile(const cal_data_t *cal, bool is_fast_rate, dsp_profile_t *p) {
    double res = (isfinite(cal->readability_g) && cal->readability_g > 0.0f) ? (double)cal->readability_g : 0.01;
    double cap = (isfinite(cal->capacity_g) && cal->capacity_g >= 50.0f) ? (double)cal->capacity_g : 5000.0;

    // Base stability & lock bands scale cleanly across 500g..200kg load cells
    double base_stab = fmax(res * 2.0, cap * 0.000008); // ~0.04g for 5 kg cell
    base_stab = clampd(base_stab, 0.02, fmax(0.05, cap * 0.0005));

    p->stab_enter_g = base_stab;
    p->stab_exit_g  = base_stab * 2.25;
    p->lock_band_g  = fmax(res * 1.5, base_stab * 0.90);
    // Only guard extreme isolated glitches (> 5g), never freeze real pour onsets (0.3-1.0g)
    p->spike_guard_g = fmax(5.0, cap * 0.001);

    // AZT tracks slow drift without swallowing real incremental pours
    p->azt_rate_gs     = fmax(res * 0.5, (double)cal->azt_band_g * 0.12);
    p->azt_max_total_g = fmax((double)cal->azt_band_g * 6.0, fmax(0.5, cap * 0.002));

    // Keep pour-response thresholds crisp regardless of loadcell capacity (avoid 1.76g lag on 10kg cells)
    double pour_lo = fmax(res * 3.0, 0.14);
    double pour_hi = fmax(pour_lo * 5.0, 0.70);

    switch ((filter_preset_t)cal->filter_preset) {
        case FILTER_FAST:
            p->alpha_slow   = is_fast_rate ? 0.075 : 0.14;
            p->alpha_mid    = is_fast_rate ? 0.38  : 0.62;
            p->alpha_fast   = is_fast_rate ? 0.60  : 0.85;
            p->delta_low_g  = fmax(res * 2.0, 0.08);
            p->delta_high_g = fmax(res * 10.0, 0.45);
            break;
        case FILTER_PRECISION:
            p->alpha_slow   = is_fast_rate ? 0.015 : 0.030;
            p->alpha_mid    = is_fast_rate ? 0.22  : 0.40;
            p->alpha_fast   = is_fast_rate ? 0.42  : 0.65;
            p->delta_low_g  = fmax(res * 5.0, 0.22);
            p->delta_high_g = fmax(res * 25.0, 1.10);
            p->stab_enter_g = base_stab * 0.85;
            p->stab_exit_g  = base_stab * 2.00;
            break;
        case FILTER_BALANCED:
        default:
            // Calm at idle (0.00g) yet fast-tracking on drips/pours (3x lower lag than before)
            p->alpha_slow   = is_fast_rate ? 0.025 : 0.055;
            p->alpha_mid    = is_fast_rate ? 0.32  : 0.52;
            p->alpha_fast   = is_fast_rate ? 0.55  : 0.75;
            p->delta_low_g  = pour_lo;
            p->delta_high_g = pour_hi;
            break;
    }
}

static uint8_t update_stability_and_noise(
    dsp_state_t *st,
    double w_g,
    double raw_g,
    int32_t adc,
    int active_win,
    double cap_g,
    const dsp_profile_t *prof
) {
    if (active_win > STABILITY_WIN_MAX) {
        active_win = STABILITY_WIN_MAX;
    }
    st->stability_buf[st->stability_idx] = w_g;
    st->raw_win_buf[st->stability_idx] = raw_g;
    st->adc_win_buf[st->stability_idx] = adc;
    st->stability_idx = (st->stability_idx + 1) % STABILITY_WIN_MAX;

    if (st->stability_count < active_win) {
        st->stability_count++;
        st->stable_state = 0;
        st->stable_dwell = 0;
        return 0;
    }

    int newest = (st->stability_idx - 1 + STABILITY_WIN_MAX) % STABILITY_WIN_MAX;
    double min_v = st->stability_buf[newest];
    double max_v = st->stability_buf[newest];
    double min_r = st->raw_win_buf[newest];
    double max_r = st->raw_win_buf[newest];
    int32_t min_adc = st->adc_win_buf[newest];
    int32_t max_adc = st->adc_win_buf[newest];
    double sum_raw = st->raw_win_buf[newest];

    for (int k = 1; k < active_win; k++) {
        int idx = (newest - k + STABILITY_WIN_MAX) % STABILITY_WIN_MAX;
        double v = st->stability_buf[idx];
        double r = st->raw_win_buf[idx];
        int32_t a = st->adc_win_buf[idx];
        if (v < min_v) min_v = v;
        if (v > max_v) max_v = v;
        if (r < min_r) min_r = r;
        if (r > max_r) max_r = r;
        if (a < min_adc) min_adc = a;
        if (a > max_adc) max_adc = a;
        sum_raw += r;
    }
    double mean_raw = sum_raw / (double)active_win;
    double var_sum = 0.0;
    for (int k = 0; k < active_win; k++) {
        int idx = (newest - k + STABILITY_WIN_MAX) % STABILITY_WIN_MAX;
        double d = st->raw_win_buf[idx] - mean_raw;
        var_sum += d * d;
    }
    double inst_raw_rms = sqrt(var_sum / (double)active_win);
    // Only update baseline raw noise RMS when pan is relatively steady (ignore load steps)
    if ((max_r - min_r) <= fmax(0.50, cap_g * 0.001)) {
        if (st->noise_rms_g <= 0.0001) {
            st->noise_rms_g = inst_raw_rms;
        } else {
            st->noise_rms_g = (0.15 * inst_raw_rms) + (0.85 * st->noise_rms_g);
        }
    }
    st->p2p_adc = max_adc - min_adc;
    double span = max_v - min_v;

    if (st->stable_state == 0) {
        if (span <= prof->stab_enter_g) {
            st->stable_dwell++;
            if (st->stable_dwell >= 3) {
                st->stable_state = 1;
            }
        } else {
            st->stable_dwell = 0;
        }
    } else {
        if (span > prof->stab_exit_g) {
            st->stable_state = 0;
            st->stable_dwell = 0;
        }
    }
    return st->stable_state;
}

static void reset_dsp_after_cal(dsp_state_t *dsp, int32_t seeded_adc, double seeded_g, bool seed_initialized, int64_t now_us) {
    // Flush stale median buffer so the very next tick cannot jump back to pre-calibration values
    for (int i = 0; i < MEDIAN_WIN_SIZE; i++) {
        dsp->median_buf[i] = seeded_adc;
    }
    dsp->median_idx = 0;
    dsp->median_count = seed_initialized ? MEDIAN_WIN_SIZE : 0;

    dsp->ema1_g = seeded_g;
    dsp->ema2_g = seeded_g;
    dsp->ema_initialized = seed_initialized;
    dsp->spike_pending = false;
    dsp->prev_raw_g = seeded_g;
    dsp->has_prev_raw_g = seed_initialized;
    dsp->trend_count = 0;

    for (int i = 0; i < STABILITY_WIN_MAX; i++) {
        dsp->stability_buf[i] = seeded_g;
        dsp->raw_win_buf[i] = seeded_g;
        dsp->adc_win_buf[i] = seeded_adc;
    }
    dsp->stability_idx = 0;
    dsp->stability_count = seed_initialized ? STABILITY_WIN_MAX : 0;
    dsp->stable_state = seed_initialized ? 1 : 0;
    dsp->stable_dwell = seed_initialized ? 3 : 0;
    dsp->has_lock = seed_initialized;
    dsp->locked_w_g = seeded_g;

    dsp->azt_offset_g = 0.0;
    // Pre-arm AZT immediately after calibration (eliminates 1.5s blind window)
    dsp->azt_eligible_since_us = seed_initialized ? (now_us - AZT_DWELL_US) : 0;
    dsp->azt_active = seed_initialized;
    dsp->last_step_ref_g = seeded_g;
    dsp->last_w_final = seeded_g;
    dsp->load_start_us = now_us;
}

static void publish_cmd_result(
    metrology_cmd_kind_t kind,
    bool ok,
    metrology_cmd_err_t err,
    const cal_data_t *cal,
    nvs_cal_status_t nvs_status
) {
    atomic_store_explicit(&g_metrology_shared.last_cmd_kind, (int32_t)kind, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.last_cmd_ok, ok, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.last_cmd_err, (int32_t)err, memory_order_release);
    if (cal != NULL) {
        atomic_store_explicit(
            &g_metrology_shared.last_cal_scale_micro,
            (int64_t)llround((double)cal->scale_factor * 1000000.0),
            memory_order_release
        );
        atomic_store_explicit(&g_metrology_shared.last_cal_zero_val, cal->zero_offset, memory_order_release);
        atomic_store_explicit(&g_metrology_shared.last_cal_toff_centic, (int32_t)lroundf(cal->temp_offset_c * 100.0f), memory_order_release);
        atomic_store_explicit(&g_metrology_shared.last_cal_flags, cal->cal_flags, memory_order_release);
        atomic_store_explicit(&g_metrology_shared.last_cal_count, cal->cal_count, memory_order_release);
    }
    atomic_store_explicit(&g_metrology_shared.last_nvs_status, (uint8_t)nvs_status, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.last_cmd_done, true, memory_order_release);
}

static void fill_snapshot_meta(
    metrology_snapshot_t *snap,
    const cal_data_t *cal,
    const dsp_state_t *dsp,
    bool used_defaults,
    nvs_cal_status_t nvs_status,
    bool saturated,
    bool overload
) {
    snap->zero_offset = cal->zero_offset;
    snap->calibrated = !used_defaults && ((cal->cal_flags & CAL_FLAG_SPAN_DONE) != 0);
    snap->scale_factor = cal->scale_factor;
    snap->temp_offset_c = cal->temp_offset_c;
    snap->cal_flags = cal->cal_flags;
    snap->cal_count = cal->cal_count;
    snap->nvs_status = (uint8_t)nvs_status;
    snap->loadcell_type = cal->loadcell_type;
    snap->filter_preset = cal->filter_preset;
    snap->saturated = saturated;
    snap->overload = overload;
    snap->azt_active = dsp->azt_active;
    snap->capacity_g = cal->capacity_g;
    snap->readability_g = cal->readability_g;
    snap->azt_band_g = cal->azt_band_g;
    snap->zero_deadband_g = cal->zero_deadband_g;
    snap->thermal_drift_coeff = cal->thermal_drift_coeff;
    snap->temp_cal_ref = cal->temp_cal_ref;
    snap->overload_pct = cal->overload_pct;
    snap->rated_mv_per_v = cal->rated_mv_per_v;
    snap->ref_mass_g = cal->ref_mass_g;
    snap->sps_hz = (dsp->avg_dt_ms > 0.1) ? (float)(1000.0 / dsp->avg_dt_ms) : 0.0f;
    snap->noise_rms_g = (float)dsp->noise_rms_g;
    snap->p2p_adc = dsp->p2p_adc;
}

static void metrology_task(void *arg) {
    (void)arg;
    cal_data_t cal;
    bool used_defaults = true;
    nvs_cal_status_t nvs_status = NVS_STATUS_DEFAULTS;
    nvs_storage_load_cal(&cal, &used_defaults, &nvs_status);

    dsp_state_t dsp;
    memset(&dsp, 0, sizeof(dsp));
    dsp.startup_discard_left = STARTUP_DISCARD_COUNT;
    dsp.avg_dt_ms = 12.5; // expect 80 SPS default until measured
    dsp.load_start_us = esp_timer_get_time();

    ESP_ERROR_CHECK(bsp_hx711_init(xTaskGetCurrentTaskHandle()));
    bsp_hx711_reset_pulse();
    ESP_ERROR_CHECK(esp_task_wdt_add(NULL));
    ESP_LOGI(TAG,
             "Core 1 Metrology v1.2 started (nvs=%u defaults=%d cap=%.0fg lc=%u flt=%u k_temp=%.4f azt=%.3fg dz=%.3fg)",
             (unsigned)nvs_status, used_defaults, (double)cal.capacity_g,
             (unsigned)cal.loadcell_type, (unsigned)cal.filter_preset,
             (double)cal.thermal_drift_coeff, (double)cal.azt_band_g, (double)cal.zero_deadband_g);

    uint8_t current_stable = 0;
    int64_t last_valid_us = 0;
    int64_t last_reset_us = 0;
    int64_t last_diag_log_us = 0;
    bool has_valid_sample = false;
    metrology_snapshot_t last_snap;
    memset(&last_snap, 0, sizeof(last_snap));
    last_snap.timestamp_ms = (uint64_t)(esp_timer_get_time() / 1000LL);
    fill_snapshot_meta(&last_snap, &cal, &dsp, used_defaults, nvs_status, false, false);
    metrology_publish_snapshot(&last_snap);

    while (1) {
        esp_task_wdt_reset();
        if (gpio_get_level(PIN_HX711_DOUT) != 0) {
            ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(HX711_WAIT_MS));
        } else {
            ulTaskNotifyTake(pdTRUE, 0);
        }

        int32_t raw_adc = 0;
        bool saturated = false;
        bool hx711_ready = bsp_hx711_read_raw(&raw_adc, &saturated);
        ulTaskNotifyTake(pdTRUE, 0);

        int64_t loop_now_us = esp_timer_get_time();

        // Hardware-independent commands
        if (atomic_exchange_explicit(&g_metrology_shared.cmd_factory_reset, false, memory_order_acq_rel)) {
            esp_err_t r = nvs_storage_factory_reset(&cal);
            dsp.tare_offset_g = 0.0;
            dsp.burst_mode = CAL_BURST_NONE;
            atomic_store_explicit(&g_metrology_shared.cal_burst_active, false, memory_order_release);
            used_defaults = true;
            nvs_status = (r == ESP_OK) ? NVS_STATUS_DEFAULTS : NVS_STATUS_SAVE_ERROR;
            reset_dsp_after_cal(&dsp, 0, 0.0, false, loop_now_us);
            publish_cmd_result(CMD_ACK_FACTORY_RESET, r == ESP_OK, (r == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal, nvs_status);
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_set_loadcell, false, memory_order_acq_rel)) {
            loadcell_cmd_cfg_t req = g_metrology_shared.pending_lc_cfg;
            cal_data_t updated = cal;
            if (req.use_preset_defaults) {
                nvs_storage_apply_loadcell_preset(&updated, (loadcell_type_t)req.loadcell_type, req.capacity_g);
            } else {
                updated.loadcell_type = req.loadcell_type;
                updated.capacity_g = req.capacity_g;
            }
            if (req.has_filter_preset) updated.filter_preset = req.filter_preset;
            if (req.has_readability)   updated.readability_g = req.readability_g;
            if (req.has_azt)           updated.azt_band_g = req.azt_band_g;
            if (req.has_deadband)      updated.zero_deadband_g = req.zero_deadband_g;
            if (req.has_k_temp)        updated.thermal_drift_coeff = req.thermal_drift_coeff;
            if (req.has_overload_pct)  updated.overload_pct = req.overload_pct;
            if (req.has_mv_per_v)      updated.rated_mv_per_v = req.rated_mv_per_v;

            if (!nvs_storage_validate_cal(&updated)) {
                publish_cmd_result(CMD_ACK_SET_LOADCELL, false, CMD_ERR_INVALID_ARG, &cal, nvs_status);
            } else {
                esp_err_t s_err = nvs_storage_save_cal(&updated);
                if (s_err == ESP_OK) {
                    cal = updated;
                    nvs_status = NVS_STATUS_OK;
                    dsp.has_lock = false;
                    dsp.azt_offset_g = 0.0;
                    dsp.azt_eligible_since_us = 0;
                    publish_cmd_result(CMD_ACK_SET_LOADCELL, true, CMD_ERR_NONE, &cal, nvs_status);
                } else {
                    nvs_status = NVS_STATUS_SAVE_ERROR;
                    publish_cmd_result(CMD_ACK_SET_LOADCELL, false, CMD_ERR_NVS_FAIL, &cal, nvs_status);
                }
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal_temp, false, memory_order_acq_rel)) {
            int32_t ref_centic = atomic_load_explicit(&g_metrology_shared.cal_temp_centic, memory_order_acquire);
            float ref_c = (float)ref_centic / 100.0f;
            if (!atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire)) {
                publish_cmd_result(CMD_ACK_CAL_TEMP, false, CMD_ERR_PROBE_DISCONNECTED, &cal, nvs_status);
            } else {
                float raw_c = (float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f;
                cal.temp_offset_c = ref_c - raw_c;
                cal.temp_cal_ref = ref_c;
                cal.cal_flags |= CAL_FLAG_TEMP_DONE;
                cal.cal_count++;
                esp_err_t s_err = nvs_storage_save_cal(&cal);
                if (s_err == ESP_OK) {
                    nvs_status = NVS_STATUS_OK;
                    dsp.temp_bias_blend_g = 0.0;
                } else {
                    nvs_status = NVS_STATUS_SAVE_ERROR;
                }
                publish_cmd_result(CMD_ACK_CAL_TEMP, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal, nvs_status);
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_tare, false, memory_order_acq_rel)) {
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_TARE, false, CMD_ERR_HX711_NO_SIGNAL, &cal, nvs_status);
            } else if (!dsp.ema_initialized || dsp.startup_discard_left > 0) {
                publish_cmd_result(CMD_ACK_TARE, false, CMD_ERR_BUSY, &cal, nvs_status);
            } else {
                // Anchor tare to equilibrium EMA2 (last_w_final) and keep AZT pre-armed with zero blind window
                dsp.tare_offset_g = dsp.last_w_final;
                dsp.azt_offset_g = 0.0;
                dsp.azt_eligible_since_us = loop_now_us - AZT_DWELL_US;
                dsp.azt_active = true;
                dsp.has_lock = true;
                dsp.locked_w_g = dsp.last_w_final;
                dsp.stable_state = 1;
                dsp.stable_dwell = 3;
                dsp.load_start_us = loop_now_us;
                ESP_LOGI(TAG, "TARE set: tare=%.3fg raw_rms=%.3fg zero=%ld",
                         dsp.tare_offset_g, dsp.noise_rms_g, (long)cal.zero_offset);
                publish_cmd_result(CMD_ACK_TARE, true, CMD_ERR_NONE, &cal, nvs_status);
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal_zero, false, memory_order_acq_rel)) {
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_CAL_ZERO, false, CMD_ERR_HX711_NO_SIGNAL, &cal, nvs_status);
            } else if (dsp.burst_mode != CAL_BURST_NONE || !dsp.ema_initialized || dsp.startup_discard_left > 0) {
                publish_cmd_result(CMD_ACK_CAL_ZERO, false, CMD_ERR_BUSY, &cal, nvs_status);
            } else {
                dsp.burst_mode = CAL_BURST_ZERO;
                dsp.burst_idx = 0;
                dsp.burst_filled = 0;
                dsp.burst_total_ticks = 0;
                atomic_store_explicit(&g_metrology_shared.cal_burst_active, true, memory_order_release);
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal, false, memory_order_acq_rel)) {
            int32_t target_centig = atomic_load_explicit(&g_metrology_shared.cal_target_centig, memory_order_acquire);
            double ref_g = (double)target_centig / 100.0;
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_HX711_NO_SIGNAL, &cal, nvs_status);
            } else if (dsp.burst_mode != CAL_BURST_NONE || !dsp.ema_initialized || dsp.startup_discard_left > 0) {
                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_BUSY, &cal, nvs_status);
            } else if (ref_g <= 0.0) {
                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_INVALID_ARG, &cal, nvs_status);
            } else {
                dsp.burst_mode = CAL_BURST_SPAN;
                dsp.burst_idx = 0;
                dsp.burst_filled = 0;
                dsp.burst_total_ticks = 0;
                dsp.burst_ref_g = ref_g;
                atomic_store_explicit(&g_metrology_shared.cal_burst_active, true, memory_order_release);
            }
        }

        if (!hx711_ready) {
            bool signal_lost = !has_valid_sample || ((loop_now_us - last_valid_us) >= HX711_SIGNAL_LOSS_US);
            if (signal_lost) {
                metrology_snapshot_t snap;
                memset(&snap, 0, sizeof(snap));
                snap.timestamp_ms = (uint64_t)(loop_now_us / 1000LL);
                snap.hx711_ok = false;
                fill_snapshot_meta(&snap, &cal, &dsp, used_defaults, nvs_status, false, false);
                last_snap = snap;
                metrology_publish_snapshot(&snap);

                // Auto-recover wedged HX711 with throttled reset pulse
                if ((loop_now_us - last_valid_us) >= HX711_RESET_AFTER_US &&
                    (loop_now_us - last_reset_us) >= HX711_RESET_COOLDOWN) {
                    last_reset_us = loop_now_us;
                    dsp.startup_discard_left = STARTUP_DISCARD_COUNT;
                    bsp_hx711_reset_pulse();
                }
            } else {
                last_snap.timestamp_ms = (uint64_t)(loop_now_us / 1000LL);
                metrology_publish_snapshot(&last_snap);
            }
            if ((loop_now_us - last_diag_log_us) >= 2000000LL) {
                last_diag_log_us = loop_now_us;
                ESP_LOGW(TAG, "HX711 waiting/no signal (DOUT=%d, signal_lost=%d)",
                         gpio_get_level(PIN_HX711_DOUT), signal_lost);
            }
            continue;
        }

        // Discard initial post-boot / post-reset HX711 settling conversions
        if (dsp.startup_discard_left > 0) {
            dsp.startup_discard_left--;
            last_valid_us = loop_now_us;
            continue;
        }

        has_valid_sample = true;
        last_valid_us = loop_now_us;

        if (dsp.prev_sample_us > 0) {
            double dt_ms = (double)(loop_now_us - dsp.prev_sample_us) / 1000.0;
            if (dt_ms >= 5.0 && dt_ms <= 200.0) {
                dsp.avg_dt_ms = (0.15 * dt_ms) + (0.85 * dsp.avg_dt_ms);
            }
        }
        dsp.prev_sample_us = loop_now_us;
        bool is_fast_rate = (dsp.avg_dt_ms < 30.0);
        double dt_s = clampd(dsp.avg_dt_ms / 1000.0, 0.005, 0.25);

        dsp_profile_t prof;
        build_dsp_profile(&cal, is_fast_rate, &prof);

        // 1. Rate-aware Moving Median Filter (N=5 @ 80 SPS = 25ms lag, N=3 @ 10 SPS = 89ms lag)
        int med_win = is_fast_rate ? MEDIAN_WIN_SIZE : 3;
        dsp.median_buf[dsp.median_idx] = raw_adc;
        dsp.median_idx = (dsp.median_idx + 1) % MEDIAN_WIN_SIZE;
        if (dsp.median_count < MEDIAN_WIN_SIZE) {
            dsp.median_count++;
        }
        int32_t recent_med[MEDIAN_WIN_SIZE];
        int use_count = (dsp.median_count < med_win) ? dsp.median_count : med_win;
        for (int k = 0; k < use_count; k++) {
            int idx = (dsp.median_idx - 1 - k + MEDIAN_WIN_SIZE) % MEDIAN_WIN_SIZE;
            recent_med[k] = dsp.median_buf[idx];
        }
        int32_t median_adc = compute_median_5(recent_med, use_count);

        double safe_scale = (isfinite(cal.scale_factor) && fabsf(cal.scale_factor) >= 0.01f)
            ? (double)cal.scale_factor
            : 420.0;
        double raw_g = (double)(median_adc - cal.zero_offset) / safe_scale;

        // Track directional velocity/trend to stay calm on idle noise while reacting immediately to pours/drips
        if (!dsp.has_prev_raw_g) {
            dsp.prev_raw_g = raw_g;
            dsp.has_prev_raw_g = true;
            dsp.trend_count = 0;
        } else {
            double d_raw = raw_g - dsp.prev_raw_g;
            dsp.prev_raw_g = raw_g;
            double noise_step = fmax(0.025, dsp.noise_rms_g * 0.80);
            if (fabs(d_raw) >= noise_step) {
                int sgn = (d_raw > 0.0) ? 1 : -1;
                if (dsp.trend_count * sgn >= 0) {
                    dsp.trend_count += sgn;
                    if (dsp.trend_count > 6) dsp.trend_count = 6;
                    if (dsp.trend_count < -6) dsp.trend_count = -6;
                } else {
                    dsp.trend_count = sgn;
                }
            } else {
                dsp.trend_count /= 2;
            }
        }
        bool is_trending = (abs(dsp.trend_count) >= 3);

        // 2. Extreme Spike Confirmation Guard (ignores real pour starts; blocks multi-gram EMI glitches)
        double guarded_g = raw_g;
        if (dsp.ema_initialized && !saturated) {
            double dev = fabs(raw_g - dsp.ema2_g);
            if (dev > prof.spike_guard_g && dsp.stable_state == 1) {
                if (!dsp.spike_pending) {
                    dsp.spike_pending = true;
                    dsp.spike_candidate_g = raw_g;
                    guarded_g = dsp.ema2_g;
                } else {
                    double agree = fabs(raw_g - dsp.spike_candidate_g);
                    if (agree <= dev * 0.5 + prof.stab_exit_g) {
                        dsp.spike_pending = false; // confirmed real step load!
                        guarded_g = raw_g;
                    } else {
                        dsp.spike_candidate_g = raw_g;
                        guarded_g = dsp.ema2_g;
                    }
                }
            } else {
                dsp.spike_pending = false;
            }
        }

        // 3. Trend- & Magnitude-Aware Cascaded 2nd-Order EMA (clean smoothstep, zero discontinuity)
        if (!dsp.ema_initialized) {
            dsp.ema1_g = guarded_g;
            dsp.ema2_g = guarded_g;
            dsp.ema_initialized = true;
        } else {
            double delta = fabs(guarded_g - dsp.ema2_g);
            double alpha = prof.alpha_slow;
            if (delta >= prof.delta_high_g) {
                alpha = prof.alpha_fast;
            } else if (is_trending) {
                double s = smoothstep(prof.delta_low_g * 0.5, prof.delta_high_g, delta);
                alpha = prof.alpha_mid + s * (prof.alpha_fast - prof.alpha_mid);
            } else if (delta > prof.delta_low_g) {
                double s = smoothstep(prof.delta_low_g, prof.delta_high_g, delta);
                alpha = prof.alpha_slow + s * (prof.alpha_mid - prof.alpha_slow);
            }
            dsp.ema1_g = (alpha * guarded_g) + ((1.0 - alpha) * dsp.ema1_g);
            dsp.ema2_g = (alpha * dsp.ema1_g) + ((1.0 - alpha) * dsp.ema2_g);
        }

        // 4. Bumpless Thermal Drift Compensation (default k_temp = 0.0f -> zero phantom drift)
        bool temp_avail = atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire);
        double temp_comp_g = 0.0;
        if (temp_avail && fabsf(cal.thermal_drift_coeff) > 1e-6f) {
            double t_cur = ((double)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0)
                + (double)cal.temp_offset_c;
            temp_comp_g = (double)cal.thermal_drift_coeff * (t_cur - (double)cal.temp_cal_ref);
        }
        if (temp_avail != dsp.prev_temp_avail) {
            dsp.temp_bias_blend_g += (dsp.last_temp_comp_g - temp_comp_g);
            dsp.prev_temp_avail = temp_avail;
        }
        dsp.temp_bias_blend_g *= 0.96; // smoothly decay transition offset
        if (fabs(dsp.temp_bias_blend_g) < 0.0005) dsp.temp_bias_blend_g = 0.0;
        dsp.last_temp_comp_g = temp_comp_g;
        double w_temp = dsp.ema2_g - temp_comp_g - dsp.temp_bias_blend_g;

        // 5. Gated Creep Compensation (only when actual load > threshold is on the pan)
        int64_t now_us = esp_timer_get_time();
        double creep_thresh = fmax(2.0, (double)cal.capacity_g * 0.002);
        if (fabs(w_temp - dsp.last_step_ref_g) > creep_thresh) {
            dsp.load_start_us = now_us;
            dsp.last_step_ref_g = w_temp;
        }
        double w_final = w_temp;
        if (fabsf(cal.creep_decay_coeff) > 1e-6f && fabs(w_temp - dsp.tare_offset_g) > creep_thresh) {
            double elapsed_s = (double)(now_us - dsp.load_start_us) / 1000000.0;
            if (elapsed_s > 0.0) {
                w_final -= (double)cal.creep_decay_coeff * log(1.0 + (elapsed_s / CREEP_TAU_SECONDS));
            }
        }
        dsp.last_w_final = w_final;

        // 6. Stability & Honest Pre-EMA Raw Noise Estimator (capacity- & preset-aware)
        int active_stab_win = is_fast_rate ? STABILITY_WIN_80SPS : STABILITY_WIN_10SPS;
        current_stable = update_stability_and_noise(&dsp, w_final, raw_g, median_adc, active_stab_win, (double)cal.capacity_g, &prof);

        // Self-adaptive noise-aware AZT & deadband (never drops out on real +/-0.05g RMS HX711 noise)
        double cap_d = (isfinite(cal.capacity_g) && cal.capacity_g >= 50.0f) ? (double)cal.capacity_g : 5000.0;
        double eff_azt_band_g = fmax((double)cal.azt_band_g, fmin(fmax(0.45, cap_d * 0.00015), dsp.noise_rms_g * 4.0));
        double eff_deadband_g = fmax((double)cal.zero_deadband_g, fmin(fmax(0.20, cap_d * 0.00008), dsp.noise_rms_g * 2.5));
        double eff_azt_rate_gs = fmax(prof.azt_rate_gs, fmax(0.02, eff_azt_band_g * 0.20));

        // 7. Auto-Zero Tracking (AZT): strictly paused when pouring/trending so slow drips are never eaten
        double pre_azt_net = w_final - dsp.tare_offset_g - dsp.azt_offset_g;
        if (cal.azt_band_g > 0.0001f &&
            current_stable == 1 &&
            !is_trending &&
            dsp.burst_mode == CAL_BURST_NONE &&
            fabs(pre_azt_net) <= eff_azt_band_g) {
            if (dsp.azt_eligible_since_us == 0) {
                dsp.azt_eligible_since_us = now_us;
            }
            if ((now_us - dsp.azt_eligible_since_us) >= AZT_DWELL_US) {
                dsp.azt_active = true;
                double max_step = eff_azt_rate_gs * dt_s;
                double correction = clampd(pre_azt_net, -max_step, max_step);
                dsp.azt_offset_g = clampd(dsp.azt_offset_g + correction, -prof.azt_max_total_g, prof.azt_max_total_g);
            } else {
                dsp.azt_active = false;
            }
        } else {
            dsp.azt_eligible_since_us = 0;
            dsp.azt_active = false;
        }

        // 8. Adaptive Display Lock
        double net_tracked = w_final - dsp.tare_offset_g - dsp.azt_offset_g;
        if (current_stable == 1) {
            double locked_net = dsp.locked_w_g - dsp.tare_offset_g - dsp.azt_offset_g;
            if (!dsp.has_lock || fabs(net_tracked - locked_net) >= prof.lock_band_g) {
                dsp.locked_w_g = w_final;
                dsp.has_lock = true;
            }
        } else {
            dsp.has_lock = false;
            dsp.locked_w_g = w_final;
        }

        // 9. Sliding IQR Trimmed-Mean Calibration Collector (64 @ 80 SPS / 24 @ 10 SPS)
        if (dsp.burst_mode != CAL_BURST_NONE) {
            int burst_target = is_fast_rate ? CAL_BURST_80SPS : CAL_BURST_10SPS;
            int max_ticks = is_fast_rate ? CAL_SETTLE_MAX_80SPS : CAL_SETTLE_MAX_10SPS;

            dsp.burst_buf[dsp.burst_idx] = median_adc;
            dsp.burst_idx = (dsp.burst_idx + 1) % burst_target;
            if (dsp.burst_filled < burst_target) {
                dsp.burst_filled++;
            }
            dsp.burst_total_ticks++;

            if (dsp.burst_filled >= burst_target) {
                int32_t tmp[CAL_BURST_MAX];
                for (int i = 0; i < burst_target; i++) {
                    tmp[i] = dsp.burst_buf[i];
                }
                sort_int32(tmp, burst_target);
                // 25% trim from each tail (robust IQR trimmed mean)
                int trim = burst_target / 4;
                int kept = burst_target - (2 * trim);
                int32_t trimmed_spread = tmp[burst_target - 1 - trim] - tmp[trim];

                double tol_g = fmax((double)cal.readability_g * 6.0, (double)cal.capacity_g * 0.00008);
                tol_g = clampd(tol_g, 0.08, 10.0);
                double scale_ref = (fabsf(cal.scale_factor) >= 1.0f) ? (double)fabsf(cal.scale_factor) : 420.0;
                int32_t max_spread_adc = (int32_t)(tol_g * scale_ref);
                if (max_spread_adc < 120) max_spread_adc = 120;

                if (trimmed_spread <= max_spread_adc) {
                    int64_t sum = 0;
                    for (int i = trim; i < burst_target - trim; i++) {
                        sum += (int64_t)tmp[i];
                    }
                    int32_t avg_adc = (int32_t)(sum / kept);

                    if (dsp.burst_mode == CAL_BURST_ZERO) {
                        cal.zero_offset = avg_adc;
                        cal.cal_flags |= CAL_FLAG_ZERO_DONE;
                        cal.cal_count++;
                        if (temp_avail) {
                            cal.temp_cal_ref = ((float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f)
                                + cal.temp_offset_c;
                        }
                        dsp.tare_offset_g = 0.0;
                        reset_dsp_after_cal(&dsp, avg_adc, 0.0, true, now_us);
                        current_stable = 1;
                        ESP_LOGI(TAG, "CAL_ZERO saved: zero=%ld (raw_rms=%.3fg)", (long)avg_adc, dsp.noise_rms_g);
                        esp_err_t s_err = nvs_storage_save_cal(&cal);
                        nvs_status = (s_err == ESP_OK) ? NVS_STATUS_OK : NVS_STATUS_SAVE_ERROR;
                        publish_cmd_result(CMD_ACK_CAL_ZERO, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal, nvs_status);
                    } else {
                        int32_t delta_adc = avg_adc - cal.zero_offset;
                        if (llabs((long long)delta_adc) <= 200LL) {
                            publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_LOW_ADC_DELTA, &cal, nvs_status);
                        } else {
                            double new_scale = (double)delta_adc / dsp.burst_ref_g;
                            if (!isfinite(new_scale) || fabs(new_scale) < 0.05 || fabs(new_scale) > 200000.0) {
                                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_SCALE_OUT_OF_RANGE, &cal, nvs_status);
                            } else {
                                cal.scale_factor = (float)new_scale;
                                cal.ref_mass_g = (float)dsp.burst_ref_g;
                                cal.cal_flags |= CAL_FLAG_SPAN_DONE;
                                cal.cal_count++;
                                if (temp_avail) {
                                    cal.temp_cal_ref = ((float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f)
                                        + cal.temp_offset_c;
                                }
                                esp_err_t s_err = nvs_storage_save_cal(&cal);
                                used_defaults = (s_err != ESP_OK);
                                nvs_status = (s_err == ESP_OK) ? NVS_STATUS_OK : NVS_STATUS_SAVE_ERROR;
                                double seeded_g = (double)(avg_adc - cal.zero_offset) / new_scale;
                                dsp.tare_offset_g = 0.0;
                                reset_dsp_after_cal(&dsp, avg_adc, seeded_g, true, now_us);
                                current_stable = 1;
                                publish_cmd_result(CMD_ACK_CAL_SPAN, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal, nvs_status);
                            }
                        }
                    }
                    dsp.burst_mode = CAL_BURST_NONE;
                    atomic_store_explicit(&g_metrology_shared.cal_burst_active, false, memory_order_release);
                } else if (dsp.burst_total_ticks >= max_ticks) {
                    cal_burst_mode_t aborted = dsp.burst_mode;
                    dsp.burst_mode = CAL_BURST_NONE;
                    atomic_store_explicit(&g_metrology_shared.cal_burst_active, false, memory_order_release);
                    publish_cmd_result(
                        (aborted == CAL_BURST_ZERO) ? CMD_ACK_CAL_ZERO : CMD_ACK_CAL_SPAN,
                        false,
                        CMD_ERR_UNSTABLE_LOAD,
                        &cal,
                        nvs_status
                    );
                }
            }
        }

        // 10. Noise-Aware Zero Deadband Snap (only when idle & non-trending) + Negative-Zero Cleanup
        double net_w = (dsp.has_lock ? dsp.locked_w_g : w_final) - dsp.tare_offset_g - dsp.azt_offset_g;
        if (current_stable == 1 && !is_trending && fabs(net_w) <= eff_deadband_g) {
            net_w = 0.0;
        } else if (fabs(net_w) < 0.005) {
            net_w = 0.0;
        }

        double ovl_limit_g = (double)cal.capacity_g * ((double)cal.overload_pct / 100.0);
        bool overload = saturated || (fabs(net_w) >= ovl_limit_g);

        metrology_snapshot_t snap;
        memset(&snap, 0, sizeof(snap));
        snap.weight_g = (float)net_w;
        snap.raw_adc = median_adc;
        snap.stable = current_stable;
        snap.timestamp_ms = (uint64_t)(now_us / 1000LL);
        snap.hx711_ok = true;
        fill_snapshot_meta(&snap, &cal, &dsp, used_defaults, nvs_status, saturated, overload);
        last_snap = snap;
        metrology_publish_snapshot(&snap);

        if ((now_us - last_diag_log_us) >= 2000000LL) {
            last_diag_log_us = now_us;
            ESP_LOGI(TAG,
                     "hx711=OK sps=%.1f raw=%ld zero=%ld scale=%.4f w=%.2fg st=%u rms=%.3fg azt=%d ovl=%d sat=%d nvs=%u",
                     (double)snap.sps_hz, (long)median_adc, (long)cal.zero_offset, (double)cal.scale_factor,
                     (double)snap.weight_g, (unsigned)current_stable, (double)snap.noise_rms_g,
                     dsp.azt_active ? 1 : 0, overload ? 1 : 0, saturated ? 1 : 0, (unsigned)nvs_status);
        }
    }
}

esp_err_t metrology_engine_start(void) {
    BaseType_t ok = xTaskCreatePinnedToCore(
        metrology_task,
        "metrology_c1",
        6144, // Extra stack headroom for double-precision DSP, 64-sample sort buffer, NVS & logging
        NULL,
        configMAX_PRIORITIES - 2,
        NULL,
        1 // APP_CPU (Core 1)
    );
    return (ok == pdPASS) ? ESP_OK : ESP_ERR_NO_MEM;
}
