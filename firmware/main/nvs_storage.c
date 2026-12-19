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
static const char *NVS_KEY_CAL = "cal_v2";

static uint32_t compute_cal_crc(const cal_data_t *cal) {
    return esp_rom_crc32_le(0, (const uint8_t *)cal, offsetof(cal_data_t, crc32));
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

void nvs_storage_defaults(cal_data_t *out) {
    memset(out, 0, sizeof(*out));
    out->zero_offset = 0;
    out->scale_factor = 420.0f;
    out->temp_cal_ref = 25.0f;
    out->thermal_drift_coeff = 0.02f;
    out->creep_decay_coeff = 0.0f;
    out->temp_offset_c = 0.0f;
    out->crc32 = compute_cal_crc(out);
}

static bool is_cal_valid(const cal_data_t *cal) {
    if (cal == NULL) return false;
    if (!isfinite(cal->scale_factor) || fabsf(cal->scale_factor) < 0.01f) return false;
    if (!isfinite(cal->temp_cal_ref) || !isfinite(cal->thermal_drift_coeff) ||
        !isfinite(cal->creep_decay_coeff) || !isfinite(cal->temp_offset_c)) {
        return false;
    }
    return true;
}

esp_err_t nvs_storage_load_cal(cal_data_t *out, bool *used_defaults) {
    if (used_defaults) {
        *used_defaults = true;
    }

    nvs_handle_t handle;
    esp_err_t err = nvs_open(NVS_NAMESPACE, NVS_READONLY, &handle);
    if (err != ESP_OK) {
        nvs_storage_defaults(out);
        return (err == ESP_ERR_NVS_NOT_FOUND) ? ESP_OK : err;
    }

    size_t len = sizeof(cal_data_t);
    cal_data_t loaded;
    err = nvs_get_blob(handle, NVS_KEY_CAL, &loaded, &len);
    nvs_close(handle);

    if (err != ESP_OK || len != sizeof(cal_data_t) || compute_cal_crc(&loaded) != loaded.crc32 || !is_cal_valid(&loaded)) {
        ESP_LOGW(TAG, "NVS calibration missing or CRC mismatch; falling back to safe defaults");
        nvs_storage_defaults(out);
        return ESP_OK;
    }

    *out = loaded;
    if (used_defaults) {
        *used_defaults = false;
    }
    return ESP_OK;
}

esp_err_t nvs_storage_save_cal(cal_data_t *cal) {
    if (!is_cal_valid(cal)) {
        return ESP_ERR_INVALID_ARG;
    }
    cal->crc32 = compute_cal_crc(cal);

    nvs_handle_t handle;
    esp_err_t err = nvs_open(NVS_NAMESPACE, NVS_READWRITE, &handle);
    if (err != ESP_OK) {
        return err;
    }

    err = nvs_set_blob(handle, NVS_KEY_CAL, cal, sizeof(cal_data_t));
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
    return nvs_storage_save_cal(&defaults);
}
