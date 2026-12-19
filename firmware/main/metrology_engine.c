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

#define MEDIAN_WIN_SIZE       5
#define STABILITY_WIN_10SPS   8
#define STABILITY_WIN_80SPS   24
#define STABILITY_WIN_MAX     24
#define STABILITY_ENTER_G     0.04f
#define STABILITY_EXIT_G      0.09f
#define DISPLAY_LOCK_BAND_G   0.04f
#define CREEP_TAU_SECONDS     60.0f
#define CAL_BURST_10SPS       16
#define CAL_BURST_80SPS       32
#define CAL_BURST_MAX         32
#define CAL_SETTLE_MAX_10SPS  40
#define CAL_SETTLE_MAX_80SPS  240
#define HX711_WAIT_MS         150
#define HX711_SIGNAL_LOSS_US  500000LL

typedef enum {
    CAL_BURST_NONE = 0,
    CAL_BURST_ZERO,
    CAL_BURST_SPAN,
} cal_burst_mode_t;

typedef struct {
    int32_t median_buf[MEDIAN_WIN_SIZE];
    int median_idx;
    int median_count;

    int64_t prev_sample_us;
    float avg_dt_ms;

    float ema1_g;
    float ema2_g;
    bool ema_initialized;

    float stability_buf[STABILITY_WIN_MAX];
    int stability_idx;
    int stability_count;
    uint8_t stable_state;
    int stable_dwell;

    bool has_lock;
    float locked_w_g;

    float tare_offset_g;
    int64_t load_start_us;
    float last_step_ref_g;
    float last_w_final;

    cal_burst_mode_t burst_mode;
    int32_t burst_buf[CAL_BURST_MAX];
    int burst_idx;
    int burst_filled;
    int burst_total_ticks;
    float burst_ref_g;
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

static uint8_t update_stability(dsp_state_t *st, float w_g, int active_win) {
    if (active_win > STABILITY_WIN_MAX) {
        active_win = STABILITY_WIN_MAX;
    }
    st->stability_buf[st->stability_idx] = w_g;
    st->stability_idx = (st->stability_idx + 1) % STABILITY_WIN_MAX;
    if (st->stability_count < active_win) {
        st->stability_count++;
        st->stable_state = 0;
        st->stable_dwell = 0;
        return 0;
    }

    int newest = (st->stability_idx - 1 + STABILITY_WIN_MAX) % STABILITY_WIN_MAX;
    float min_v = st->stability_buf[newest];
    float max_v = st->stability_buf[newest];
    for (int k = 1; k < active_win; k++) {
        int idx = (newest - k + STABILITY_WIN_MAX) % STABILITY_WIN_MAX;
        float v = st->stability_buf[idx];
        if (v < min_v) min_v = v;
        if (v > max_v) max_v = v;
    }
    float span = max_v - min_v;

    if (st->stable_state == 0) {
        if (span <= STABILITY_ENTER_G) {
            st->stable_dwell++;
            if (st->stable_dwell >= 2) {
                st->stable_state = 1;
            }
        } else {
            st->stable_dwell = 0;
        }
    } else {
        if (span > STABILITY_EXIT_G) {
            st->stable_state = 0;
            st->stable_dwell = 0;
        }
    }
    return st->stable_state;
}

static void reset_dsp_after_cal(dsp_state_t *dsp, float seeded_g, bool seed_initialized, int64_t now_us) {
    dsp->ema1_g = seeded_g;
    dsp->ema2_g = seeded_g;
    dsp->ema_initialized = seed_initialized;
    dsp->stability_idx = 0;
    dsp->stability_count = 0;
    dsp->stable_state = 0;
    dsp->stable_dwell = 0;
    dsp->has_lock = false;
    dsp->locked_w_g = seeded_g;
    dsp->last_step_ref_g = seeded_g;
    dsp->last_w_final = seeded_g;
    dsp->load_start_us = now_us;
}

static void publish_cmd_result(
    metrology_cmd_kind_t kind,
    bool ok,
    metrology_cmd_err_t err,
    const cal_data_t *cal
) {
    atomic_store_explicit(&g_metrology_shared.last_cmd_kind, (int32_t)kind, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.last_cmd_ok, ok, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.last_cmd_err, (int32_t)err, memory_order_release);
    if (cal != NULL) {
        atomic_store_explicit(&g_metrology_shared.last_cal_scale_milli, (int32_t)(cal->scale_factor * 1000.0f), memory_order_release);
        atomic_store_explicit(&g_metrology_shared.last_cal_zero_val, cal->zero_offset, memory_order_release);
        atomic_store_explicit(&g_metrology_shared.last_cal_toff_centic, (int32_t)(cal->temp_offset_c * 100.0f), memory_order_release);
    }
    atomic_store_explicit(&g_metrology_shared.last_cmd_done, true, memory_order_release);
}

static void metrology_task(void *arg) {
    (void)arg;
    cal_data_t cal;
    bool used_defaults = true;
    nvs_storage_load_cal(&cal, &used_defaults);

    dsp_state_t dsp;
    memset(&dsp, 0, sizeof(dsp));
    dsp.avg_dt_ms = 100.0f;
    dsp.load_start_us = esp_timer_get_time();

    ESP_ERROR_CHECK(bsp_hx711_init(xTaskGetCurrentTaskHandle()));
    ESP_ERROR_CHECK(esp_task_wdt_add(NULL));
    ESP_LOGI(TAG, "Core 1 Metrology Engine started (cal_defaults=%d)", used_defaults);

    uint8_t current_stable = 0;
    int64_t last_valid_us = 0;
    int64_t last_diag_log_us = 0;
    bool has_valid_sample = false;
    metrology_snapshot_t last_snap = {
        .weight_g = 0.0f,
        .raw_adc = 0,
        .zero_offset = cal.zero_offset,
        .stable = 0,
        .timestamp_ms = (uint64_t)(esp_timer_get_time() / 1000LL),
        .calibrated = !used_defaults,
        .hx711_ok = false,
        .scale_factor = cal.scale_factor,
        .temp_offset_c = cal.temp_offset_c,
    };

    while (1) {
        esp_task_wdt_reset();
        // Skip blocking wait if DOUT is already LOW (e.g. ready right after init)
        if (gpio_get_level(PIN_HX711_DOUT) != 0) {
            ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(HX711_WAIT_MS));
        } else {
            ulTaskNotifyTake(pdTRUE, 0);
        }

        int32_t raw_adc = 0;
        bool hx711_ready = bsp_hx711_read_raw(&raw_adc);
        // Drain any edge notification queued right as the read completed
        ulTaskNotifyTake(pdTRUE, 0);

        // Process hardware-independent commands even if HX711 is not wired yet
        if (atomic_exchange_explicit(&g_metrology_shared.cmd_factory_reset, false, memory_order_acq_rel)) {
            esp_err_t r = nvs_storage_factory_reset(&cal);
            dsp.tare_offset_g = 0.0f;
            dsp.burst_mode = CAL_BURST_NONE;
            used_defaults = true;
            publish_cmd_result(CMD_ACK_FACTORY_RESET, r == ESP_OK, (r == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal);
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal_temp, false, memory_order_acq_rel)) {
            int32_t ref_centic = atomic_load_explicit(&g_metrology_shared.cal_temp_centic, memory_order_acquire);
            float ref_c = (float)ref_centic / 100.0f;
            if (!atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire)) {
                publish_cmd_result(CMD_ACK_CAL_TEMP, false, CMD_ERR_PROBE_DISCONNECTED, &cal);
            } else {
                float raw_c = (float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f;
                cal.temp_offset_c = ref_c - raw_c;
                esp_err_t s_err = nvs_storage_save_cal(&cal);
                publish_cmd_result(CMD_ACK_CAL_TEMP, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal);
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_tare, false, memory_order_acq_rel)) {
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_TARE, false, CMD_ERR_HX711_NO_SIGNAL, &cal);
            } else {
                // Operational tare adjusts runtime offset without overwriting NVS zero_offset
                dsp.tare_offset_g = dsp.has_lock ? dsp.locked_w_g : dsp.last_w_final;
                dsp.load_start_us = esp_timer_get_time();
                publish_cmd_result(CMD_ACK_TARE, true, CMD_ERR_NONE, &cal);
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal_zero, false, memory_order_acq_rel)) {
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_CAL_ZERO, false, CMD_ERR_HX711_NO_SIGNAL, &cal);
            } else {
                dsp.burst_mode = CAL_BURST_ZERO;
                dsp.burst_idx = 0;
                dsp.burst_filled = 0;
                dsp.burst_total_ticks = 0;
            }
        }

        if (atomic_exchange_explicit(&g_metrology_shared.cmd_cal, false, memory_order_acq_rel)) {
            int32_t target_centig = atomic_load_explicit(&g_metrology_shared.cal_target_centig, memory_order_acquire);
            float ref_g = (float)target_centig / 100.0f;
            if (!hx711_ready) {
                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_HX711_NO_SIGNAL, &cal);
            } else if (ref_g <= 0.0f) {
                publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_INVALID_ARG, &cal);
            } else {
                dsp.burst_mode = CAL_BURST_SPAN;
                dsp.burst_idx = 0;
                dsp.burst_filled = 0;
                dsp.burst_total_ticks = 0;
                dsp.burst_ref_g = ref_g;
            }
        }

        int64_t loop_now_us = esp_timer_get_time();

        if (!hx711_ready) {
            bool signal_lost = !has_valid_sample || ((loop_now_us - last_valid_us) >= HX711_SIGNAL_LOSS_US);
            if (signal_lost) {
                metrology_snapshot_t snap = {
                    .weight_g = 0.0f,
                    .raw_adc = 0,
                    .zero_offset = cal.zero_offset,
                    .stable = 0,
                    .timestamp_ms = (uint64_t)(loop_now_us / 1000LL),
                    .calibrated = !used_defaults,
                    .hx711_ok = false,
                    .scale_factor = cal.scale_factor,
                    .temp_offset_c = cal.temp_offset_c,
                };
                last_snap = snap;
                metrology_publish_snapshot(&snap);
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

        has_valid_sample = true;
        last_valid_us = loop_now_us;

        if (dsp.prev_sample_us > 0) {
            float dt_ms = (float)(loop_now_us - dsp.prev_sample_us) / 1000.0f;
            if (dt_ms >= 5.0f && dt_ms <= 200.0f) {
                dsp.avg_dt_ms = (0.15f * dt_ms) + (0.85f * dsp.avg_dt_ms);
            }
        }
        dsp.prev_sample_us = loop_now_us;
        bool is_fast_rate = (dsp.avg_dt_ms < 30.0f);

        // 1. Moving Median Filter (N=5) to strip RF/EMI impulse spikes
        dsp.median_buf[dsp.median_idx] = raw_adc;
        dsp.median_idx = (dsp.median_idx + 1) % MEDIAN_WIN_SIZE;
        if (dsp.median_count < MEDIAN_WIN_SIZE) {
            dsp.median_count++;
        }
        int32_t median_adc = compute_median_5(dsp.median_buf, dsp.median_count);

        float safe_scale = (isfinite(cal.scale_factor) && fabsf(cal.scale_factor) >= 0.01f) ? cal.scale_factor : 420.0f;
        float raw_g = (float)(median_adc - cal.zero_offset) / safe_scale;

        // 2. Cascaded 2nd-Order Gain-Scheduled EMA (rate-aware 10 SPS vs 80 SPS)
        if (!dsp.ema_initialized) {
            dsp.ema1_g = raw_g;
            dsp.ema2_g = raw_g;
            dsp.ema_initialized = true;
        } else {
            float delta = fabsf(raw_g - dsp.ema2_g);
            float alpha_slow = is_fast_rate ? 0.020f : 0.07f;
            float alpha_mid  = is_fast_rate ? 0.22f  : 0.45f;
            float alpha_fast = is_fast_rate ? 0.35f  : 0.60f;
            float alpha = alpha_slow;
            if (delta >= 1.50f) {
                alpha = alpha_fast;
            } else if (delta > 0.25f) {
                float t = (delta - 0.25f) / 1.25f;
                alpha = alpha_slow + t * (alpha_mid - alpha_slow);
            }
            dsp.ema1_g = (alpha * raw_g) + ((1.0f - alpha) * dsp.ema1_g);
            dsp.ema2_g = (alpha * dsp.ema1_g) + ((1.0f - alpha) * dsp.ema2_g);
        }

        // 3. Thermal Drift Compensation: W_temp = W_filtered - k_temp * (T_current - T_cal)
        float w_temp = dsp.ema2_g;
        if (atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire)) {
            float t_cur = ((float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f) + cal.temp_offset_c;
            w_temp -= cal.thermal_drift_coeff * (t_cur - cal.temp_cal_ref);
        }

        // 4. Creep Compensation: W_final(t) = W_temp(t) - C_creep * ln(1 + t / tau)
        int64_t now_us = esp_timer_get_time();
        if (fabsf(w_temp - dsp.last_step_ref_g) > 2.0f) {
            dsp.load_start_us = now_us;
            dsp.last_step_ref_g = w_temp;
        }
        float elapsed_s = (float)(now_us - dsp.load_start_us) / 1000000.0f;
        if (elapsed_s < 0.0f) {
            elapsed_s = 0.0f;
        }
        float w_final = w_temp - (cal.creep_decay_coeff * logf(1.0f + (elapsed_s / CREEP_TAU_SECONDS)));
        dsp.last_w_final = w_final;
        int active_stab_win = is_fast_rate ? STABILITY_WIN_80SPS : STABILITY_WIN_10SPS;
        current_stable = update_stability(&dsp, w_final, active_stab_win);

        // Display lock deadband when settled (prevents ±0.03g micro-jitter while preserving drip response >= 0.04g)
        if (current_stable == 1) {
            if (!dsp.has_lock || fabsf(w_final - dsp.locked_w_g) >= DISPLAY_LOCK_BAND_G) {
                dsp.locked_w_g = w_final;
                dsp.has_lock = true;
            }
        } else {
            dsp.has_lock = false;
            dsp.locked_w_g = w_final;
        }

        // 5. Sliding Trimmed-Mean Calibration Collector (adaptive for 10 SPS & 80 SPS)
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
                int trim = (burst_target >= 24) ? 4 : 2;
                int kept = burst_target - (2 * trim);
                int32_t trimmed_spread = tmp[burst_target - 1 - trim] - tmp[trim];
                float scale_ref = (fabsf(cal.scale_factor) >= 1.0f) ? fabsf(cal.scale_factor) : 420.0f;
                int32_t max_spread_adc = (int32_t)(0.35f * scale_ref);
                if (max_spread_adc < 120) {
                    max_spread_adc = 120;
                }

                if (trimmed_spread <= max_spread_adc) {
                    int64_t sum = 0;
                    for (int i = trim; i < burst_target - trim; i++) {
                        sum += (int64_t)tmp[i];
                    }
                    int32_t avg_adc = (int32_t)(sum / kept);
                    if (dsp.burst_mode == CAL_BURST_ZERO) {
                        cal.zero_offset = avg_adc;
                        dsp.tare_offset_g = 0.0f;
                        reset_dsp_after_cal(&dsp, 0.0f, true, now_us);
                        current_stable = 0;
                        esp_err_t s_err = nvs_storage_save_cal(&cal);
                        publish_cmd_result(CMD_ACK_CAL_ZERO, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal);
                    } else {
                        int32_t delta_adc = avg_adc - cal.zero_offset;
                        if (llabs((long long)delta_adc) <= 100LL) {
                            publish_cmd_result(CMD_ACK_CAL_SPAN, false, CMD_ERR_LOW_ADC_DELTA, &cal);
                        } else {
                            cal.scale_factor = (float)delta_adc / dsp.burst_ref_g;
                            if (atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire)) {
                                cal.temp_cal_ref = ((float)atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire) / 1000.0f) + cal.temp_offset_c;
                            }
                            esp_err_t s_err = nvs_storage_save_cal(&cal);
                            used_defaults = (s_err != ESP_OK);
                            float seeded_g = (float)(avg_adc - cal.zero_offset) / cal.scale_factor;
                            dsp.tare_offset_g = 0.0f;
                            reset_dsp_after_cal(&dsp, seeded_g, true, now_us);
                            current_stable = 0;
                            publish_cmd_result(CMD_ACK_CAL_SPAN, s_err == ESP_OK, (s_err == ESP_OK) ? CMD_ERR_NONE : CMD_ERR_NVS_FAIL, &cal);
                        }
                    }
                    dsp.burst_mode = CAL_BURST_NONE;
                } else if (dsp.burst_total_ticks >= max_ticks) {
                    cal_burst_mode_t aborted = dsp.burst_mode;
                    dsp.burst_mode = CAL_BURST_NONE;
                    publish_cmd_result(
                        (aborted == CAL_BURST_ZERO) ? CMD_ACK_CAL_ZERO : CMD_ACK_CAL_SPAN,
                        false,
                        CMD_ERR_UNSTABLE_LOAD,
                        &cal
                    );
                }
            }
        }

        float net_w = dsp.locked_w_g - dsp.tare_offset_g;
        if (fabsf(net_w) < 0.005f) {
            net_w = 0.0f;
        }

        metrology_snapshot_t snap = {
            .weight_g = net_w,
            .raw_adc = median_adc,
            .zero_offset = cal.zero_offset,
            .stable = current_stable,
            .timestamp_ms = (uint64_t)(now_us / 1000LL),
            .calibrated = !used_defaults,
            .hx711_ok = true,
            .scale_factor = cal.scale_factor,
            .temp_offset_c = cal.temp_offset_c,
        };
        last_snap = snap;
        metrology_publish_snapshot(&snap);

        if ((now_us - last_diag_log_us) >= 2000000LL) {
            last_diag_log_us = now_us;
            float sps = (dsp.avg_dt_ms > 0.1f) ? (1000.0f / dsp.avg_dt_ms) : 0.0f;
            ESP_LOGI(TAG, "hx711=OK sps=%.1f raw=%ld zero=%ld scale=%.2f w=%.2fg st=%u",
                     (double)sps, (long)median_adc, (long)cal.zero_offset, (double)cal.scale_factor,
                     (double)snap.weight_g, (unsigned)current_stable);
        }
    }
}

esp_err_t metrology_engine_start(void) {
    BaseType_t ok = xTaskCreatePinnedToCore(
        metrology_task,
        "metrology_c1",
        4096,
        NULL,
        configMAX_PRIORITIES - 2,
        NULL,
        1 // APP_CPU (Core 1)
    );
    return (ok == pdPASS) ? ESP_OK : ESP_ERR_NO_MEM;
}
