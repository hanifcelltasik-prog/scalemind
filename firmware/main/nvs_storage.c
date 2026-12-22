#include "nvs_storage.h"
#include <math.h>
#include <stddef.h>
#include <string.h>
#include "esp_log.h"
#include "esp_rom_crc.h"
#include "nvs.h"
#include "nvs_flash.h"

static const char *TAG = "nvs_storage";
static const char *NVS_NAMESPACE = "smartscale";
static const char *NVS_KEY_CAL_V2 = "cal_v2";
static const char *NVS_KEY_CAL_V3 = "cal_v3";

static uint32_t compute_cal_crc_v2(const cal_data_v2_t *cal) {
    return esp_rom_crc32_le(0, (const uint8_t *)cal, offsetof(cal_data_v2_t, crc32));
}

static uint32_t compute_cal_crc_v3(const cal_data_t *cal) {
    return esp_rom_crc32_le(0, (const uint8_t *)cal, offsetof(cal_data_t, crc32));
}

static float clampf(float v, float lo, float hi) {
    if (v < lo) return lo;
    if (v > hi) return hi;
    return v;
}

esp_err_t nvs_storage_init(void) {
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_LOGW(TAG, "Erasing NVS partition due to init state %s", esp_err_to_name(err));
        ESP_ERROR_CHECK(nvs_flash_erase());
        err = nvs_flash_init();
    }
    return err;
}

void nvs_storage_apply_loadcell_preset(cal_data_t *cal, loadcell_type_t type, float capacity_g) {
    if (cal == NULL) return;
    if (!isfinite(capacity_g) || capacity_g < 50.0f) {
        switch (type) {
            case LC_BAR_PRECISION:  capacity_g = 1000.0f; break;
            case LC_PLATFORM_HEAVY: capacity_g = 50000.0f; break;
            case LC_HALF_BRIDGE:    capacity_g = 150000.0f; break;
            case LC_S_TYPE:         capacity_g = 20000.0f; break;
            case LC_BAR_STANDARD:
            case LC_CUSTOM:
            default:                capacity_g = 5000.0f; break;
        }
    }
    capacity_g = clampf(capacity_g, 50.0f, 500000.0f);

    cal->loadcell_type = (uint8_t)type;
    cal->capacity_g = capacity_g;
    cal->overload_pct = 105.0f;

    switch (type) {
        case LC_BAR_PRECISION:
            cal->readability_g = (capacity_g <= 500.0f) ? 0.005f : 0.01f;
            cal->azt_band_g = clampf(capacity_g * 0.00004f, 0.03f, 0.12f);
            cal->zero_deadband_g = clampf(capacity_g * 0.00003f, 0.02f, 0.08f);
            cal->rated_mv_per_v = 1.0f;
            cal->filter_preset = (uint8_t)FILTER_PRECISION;
            break;
        case LC_PLATFORM_HEAVY:
            cal->readability_g = (capacity_g <= 30000.0f) ? 0.5f : 1.0f;
            cal->azt_band_g = clampf(capacity_g * 0.00005f, 0.25f, 5.0f);
            cal->zero_deadband_g = clampf(capacity_g * 0.00003f, 0.15f, 3.0f);
            cal->rated_mv_per_v = 2.0f;
            cal->filter_preset = (uint8_t)FILTER_BALANCED;
            break;
        case LC_HALF_BRIDGE:
            cal->readability_g = 1.0f;
            cal->azt_band_g = clampf(capacity_g * 0.00005f, 0.5f, 10.0f);
            cal->zero_deadband_g = clampf(capacity_g * 0.00003f, 0.3f, 5.0f);
            cal->rated_mv_per_v = 1.0f;
            cal->filter_preset = (uint8_t)FILTER_BALANCED;
            break;
        case LC_S_TYPE:
            cal->readability_g = (capacity_g <= 10000.0f) ? 0.1f : 0.5f;
            cal->azt_band_g = clampf(capacity_g * 0.00004f, 0.15f, 3.0f);
            cal->zero_deadband_g = clampf(capacity_g * 0.000025f, 0.10f, 2.0f);
            cal->rated_mv_per_v = 2.0f;
            cal->filter_preset = (uint8_t)FILTER_BALANCED;
            break;
        case LC_BAR_STANDARD:
            cal->readability_g = (capacity_g <= 3000.0f) ? 0.01f : 0.02f;
            // Default 5 kg cell: azt=0.08g, deadband=0.05g -> kills 0.06g/-0.16g idle drift
            cal->azt_band_g = clampf(capacity_g * 0.000016f, 0.05f, 0.25f);
            cal->zero_deadband_g = clampf(capacity_g * 0.000010f, 0.03f, 0.15f);
            cal->rated_mv_per_v = 1.0f;
            cal->filter_preset = (uint8_t)FILTER_BALANCED;
            break;
        case LC_CUSTOM:
        default:
            if (!isfinite(cal->readability_g) || cal->readability_g <= 0.0f) cal->readability_g = 0.01f;
            if (!isfinite(cal->azt_band_g) || cal->azt_band_g < 0.0f) cal->azt_band_g = 0.08f;
            if (!isfinite(cal->zero_deadband_g) || cal->zero_deadband_g < 0.0f) cal->zero_deadband_g = 0.05f;
            if (!isfinite(cal->rated_mv_per_v) || cal->rated_mv_per_v <= 0.0f) cal->rated_mv_per_v = 2.0f;
            break;
    }
}

void nvs_storage_defaults(cal_data_t *out) {
    memset(out, 0, sizeof(*out));
    out->version = CAL_STRUCT_VERSION;
    out->zero_offset = 0;
    out->scale_factor = 420.0f;
    out->temp_cal_ref = 25.0f;
    // CRITICAL FIX: default k_temp MUST be 0.0f to eliminate phantom -0.16g drift when uncalibrated
    out->thermal_drift_coeff = 0.0f;
    out->creep_decay_coeff = 0.0f;
    out->temp_offset_c = 0.0f;
    out->cal_flags = 0;
    out->cal_count = 0;
    out->ref_mass_g = 500.0f;
    nvs_storage_apply_loadcell_preset(out, LC_BAR_STANDARD, 5000.0f);
    out->crc32 = compute_cal_crc_v3(out);
}

static bool is_cal_v2_valid(const cal_data_v2_t *cal) {
    if (cal == NULL) return false;
    if (!isfinite(cal->scale_factor) || fabsf(cal->scale_factor) < 0.01f) return false;
    if (!isfinite(cal->temp_cal_ref) || !isfinite(cal->thermal_drift_coeff) ||
        !isfinite(cal->creep_decay_coeff) || !isfinite(cal->temp_offset_c)) {
        return false;
    }
    return true;
}

bool nvs_storage_validate_cal(const cal_data_t *cal) {
    if (cal == NULL) return false;
    if (cal->version != CAL_STRUCT_VERSION) return false;
    if (!isfinite(cal->scale_factor) || fabsf(cal->scale_factor) < 0.01f || fabsf(cal->scale_factor) > 200000.0f) return false;
    if (!isfinite(cal->temp_cal_ref) || !isfinite(cal->thermal_drift_coeff) ||
        !isfinite(cal->creep_decay_coeff) || !isfinite(cal->temp_offset_c)) {
        return false;
    }
    if (fabsf(cal->thermal_drift_coeff) > 50.0f) return false;
    if (cal->loadcell_type > LC_CUSTOM) return false;
    if (cal->filter_preset > FILTER_PRECISION) return false;
    if (!isfinite(cal->capacity_g) || cal->capacity_g < 50.0f || cal->capacity_g > 500000.0f) return false;
    if (!isfinite(cal->readability_g) || cal->readability_g < 0.001f || cal->readability_g > 100.0f) return false;
    if (!isfinite(cal->azt_band_g) || cal->azt_band_g < 0.0f || cal->azt_band_g > 50.0f) return false;
    if (!isfinite(cal->zero_deadband_g) || cal->zero_deadband_g < 0.0f || cal->zero_deadband_g > 50.0f) return false;
    if (!isfinite(cal->overload_pct) || cal->overload_pct < 100.0f || cal->overload_pct > 150.0f) return false;
    if (!isfinite(cal->rated_mv_per_v) || cal->rated_mv_per_v < 0.1f || cal->rated_mv_per_v > 10.0f) return false;
    if (!isfinite(cal->ref_mass_g) || cal->ref_mass_g < 0.0f || cal->ref_mass_g > 500000.0f) return false;
    return true;
}

esp_err_t nvs_storage_load_cal(cal_data_t *out, bool *used_defaults, nvs_cal_status_t *status_out) {
    if (used_defaults) *used_defaults = true;
    if (status_out) *status_out = NVS_STATUS_DEFAULTS;

    nvs_handle_t handle;
    esp_err_t err = nvs_open(NVS_NAMESPACE, NVS_READONLY, &handle);
    if (err != ESP_OK) {
        nvs_storage_defaults(out);
        return (err == ESP_ERR_NVS_NOT_FOUND) ? ESP_OK : err;
    }

    // 1. Try current v3 layout
    size_t len_v3 = sizeof(cal_data_t);
    cal_data_t loaded_v3;
    esp_err_t err_v3 = nvs_get_blob(handle, NVS_KEY_CAL_V3, &loaded_v3, &len_v3);
    if (err_v3 == ESP_OK) {
        nvs_close(handle);
        if (len_v3 == sizeof(cal_data_t) &&
            compute_cal_crc_v3(&loaded_v3) == loaded_v3.crc32 &&
            nvs_storage_validate_cal(&loaded_v3)) {
            *out = loaded_v3;
            if (used_defaults) *used_defaults = false;
            if (status_out) *status_out = NVS_STATUS_OK;
            return ESP_OK;
        }
        ESP_LOGW(TAG, "NVS cal_v3 CRC or bounds invalid; resetting to safe defaults");
        nvs_storage_defaults(out);
        if (status_out) *status_out = NVS_STATUS_CRC_RESET;
        return ESP_OK;
    }

    // 2. Fallback read-only migration from legacy v2 layout
    size_t len_v2 = sizeof(cal_data_v2_t);
    cal_data_v2_t loaded_v2;
    esp_err_t err_v2 = nvs_get_blob(handle, NVS_KEY_CAL_V2, &loaded_v2, &len_v2);
    nvs_close(handle);

    if (err_v2 == ESP_OK &&
        len_v2 == sizeof(cal_data_v2_t) &&
        compute_cal_crc_v2(&loaded_v2) == loaded_v2.crc32 &&
        is_cal_v2_valid(&loaded_v2)) {
        nvs_storage_defaults(out);
        out->zero_offset = loaded_v2.zero_offset;
        out->scale_factor = loaded_v2.scale_factor;
        out->temp_cal_ref = loaded_v2.temp_cal_ref;
        // Clear legacy uncalibrated phantom default 0.02f if it matches verbatim
        out->thermal_drift_coeff = (fabsf(loaded_v2.thermal_drift_coeff - 0.02f) < 0.0001f)
            ? 0.0f
            : loaded_v2.thermal_drift_coeff;
        out->creep_decay_coeff = loaded_v2.creep_decay_coeff;
        out->temp_offset_c = loaded_v2.temp_offset_c;
        out->cal_flags = CAL_FLAG_ZERO_DONE | CAL_FLAG_SPAN_DONE;
        if (fabsf(loaded_v2.temp_offset_c) > 0.001f) {
            out->cal_flags |= CAL_FLAG_TEMP_DONE;
        }
        out->cal_count = 1;
        out->crc32 = compute_cal_crc_v3(out);
        if (used_defaults) *used_defaults = false;
        if (status_out) *status_out = NVS_STATUS_MIGRATED_V2;
        ESP_LOGI(TAG, "Migrated legacy cal_v2 -> cal_v3 (zero=%ld, scale=%.4f, k_temp=%.4f)",
                 (long)out->zero_offset, (double)out->scale_factor, (double)out->thermal_drift_coeff);
        // Persist migrated v3 so future boots see NVS_STATUS_OK directly
        esp_err_t mig_err = nvs_storage_save_cal(out);
        if (mig_err != ESP_OK) {
            ESP_LOGW(TAG, "Failed to persist migrated cal_v3: %s", esp_err_to_name(mig_err));
        }
        return ESP_OK;
    }

    ESP_LOGW(TAG, "NVS calibration missing; using safe defaults (v3)");
    nvs_storage_defaults(out);
    if (status_out) {
        *status_out = (err_v2 == ESP_ERR_NVS_NOT_FOUND && err_v3 == ESP_ERR_NVS_NOT_FOUND)
            ? NVS_STATUS_DEFAULTS
            : NVS_STATUS_CRC_RESET;
    }
    return ESP_OK;
}

esp_err_t nvs_storage_save_cal(cal_data_t *cal) {
    if (cal == NULL) return ESP_ERR_INVALID_ARG;
    cal->version = CAL_STRUCT_VERSION;
    cal->reserved = 0; // Deterministic padding before CRC32
    if (!nvs_storage_validate_cal(cal)) {
        return ESP_ERR_INVALID_ARG;
    }
    cal->crc32 = compute_cal_crc_v3(cal);

    nvs_handle_t handle;
    esp_err_t err = nvs_open(NVS_NAMESPACE, NVS_READWRITE, &handle);
    if (err != ESP_OK) {
        return err;
    }

    err = nvs_set_blob(handle, NVS_KEY_CAL_V3, cal, sizeof(cal_data_t));
    if (err == ESP_OK) {
        err = nvs_commit(handle);
    }
    nvs_close(handle);
    return err;
}

esp_err_t nvs_storage_factory_reset(cal_data_t *out) {
    cal_data_t defaults;
    nvs_storage_defaults(&defaults);
    if (out) {
        *out = defaults;
    }
    nvs_handle_t handle;
    esp_err_t err = nvs_open(NVS_NAMESPACE, NVS_READWRITE, &handle);
    if (err != ESP_OK) {
        return err;
    }
    // Erase both v2 and v3 keys so factory reset genuinely reverts to clean defaults
    nvs_erase_key(handle, NVS_KEY_CAL_V2);
    nvs_erase_key(handle, NVS_KEY_CAL_V3);
    err = nvs_commit(handle);
    nvs_close(handle);
    return err;
}
