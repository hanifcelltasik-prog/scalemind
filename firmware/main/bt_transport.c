#include "bt_transport.h"
#include <ctype.h>
#include <math.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "board_pins.h"
#include "bsp_button.h"
#include "driver/gpio.h"
#include "esp_bt.h"
#include "esp_bt_device.h"
#include "esp_bt_main.h"
#include "esp_gap_ble_api.h"
#include "esp_gap_bt_api.h"
#include "esp_gatt_common_api.h"
#include "esp_gatts_api.h"
#include "esp_log.h"
#include "esp_ota_ops.h"
#include "esp_spp_api.h"
#include "esp_task_wdt.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "metrology_shared.h"

static const char *TAG = "bt_transport";
static const char *DEVICE_NAME = "Scale-SamHL32D";
static const char *FW_VERSION = "1.3.0";

#define TELEMETRY_PERIOD_MS 50 // 20 Hz
#define RX_LINE_BUF_SIZE    256
#define TX_FRAME_BUF_SIZE   512
#define CMD_QUEUE_LEN       8

// BLE Custom Service & Characteristic UUIDs (PROTOCOL_CONTRACT.md)
// Service: 4FAFC201-1FB5-459E-8FCC-C5C9C331914B
// TX Notify: BEB5483E-36E1-4688-B7F5-EA07361B26A8
// RX Write:  BEB5483E-36E1-4688-B7F5-EA07361B26A9
static uint8_t s_ble_svc_uuid[16] = {
    0x4B, 0x91, 0x31, 0xC3, 0xC9, 0xC5, 0xCC, 0x8F, 0x9E, 0x45, 0xB5, 0x1F, 0x01, 0xC2, 0xAF, 0x4F
};
static const uint8_t BLE_TX_UUID[16] = {
    0xA8, 0x26, 0x1B, 0x36, 0x07, 0xEA, 0xF5, 0xB7, 0x88, 0x46, 0xE1, 0x36, 0x3E, 0x48, 0xB5, 0xBE
};
static const uint8_t BLE_RX_UUID[16] = {
    0xA9, 0x26, 0x1B, 0x36, 0x07, 0xEA, 0xF5, 0xB7, 0x88, 0x46, 0xE1, 0x36, 0x3E, 0x48, 0xB5, 0xBE
};

static atomic_uint_fast32_t s_spp_handle = 0;
static atomic_bool s_spp_connected = false;
static atomic_bool s_spp_congested = false;

static atomic_uint_fast16_t s_ble_conn_id = 0xFFFF;
static atomic_uint_fast16_t s_ble_gatts_if = ESP_GATT_IF_NONE;
static atomic_uint_fast16_t s_ble_tx_handle = 0;
static atomic_uint_fast16_t s_ble_tx_cccd_handle = 0;
static atomic_uint_fast16_t s_ble_rx_handle = 0;
static atomic_uint_fast16_t s_ble_svc_handle = 0;
static atomic_uint_fast16_t s_ble_mtu = 23;
static atomic_bool s_ble_notify_enabled = false;
static atomic_bool s_ble_congested = false;
static atomic_uint_fast8_t s_adv_config_done = 0;

static bool s_ota_confirmed = false;
static int64_t s_last_factory_reset_us = 0;

// v1.1 software-only AI Agent extensions (zero hardware changes)
typedef enum {
    LED_MODE_IDLE = 0,
    LED_MODE_LISTEN,
    LED_MODE_THINK,
    LED_MODE_ALERT,
} ai_led_mode_t;

static atomic_uint_fast8_t s_stream_rate_hz = 20;
static atomic_uint_fast8_t s_bt_led_mode = LED_MODE_IDLE;
static atomic_uint_fast8_t s_temp_led_mode = LED_MODE_IDLE;

typedef struct {
    char buf[RX_LINE_BUF_SIZE];
    size_t len;
    bool overflow;
} rx_line_acc_t;

static rx_line_acc_t s_spp_rx = {.len = 0, .overflow = false};
static rx_line_acc_t s_ble_rx = {.len = 0, .overflow = false};
static QueueHandle_t s_cmd_queue = NULL;

static esp_ble_adv_data_t s_ble_adv_data = {
    .set_scan_rsp = false,
    .include_name = false,
    .include_txpower = true,
    .min_interval = 0x0006,
    .max_interval = 0x0010,
    .appearance = 0x00,
    .manufacturer_len = 0,
    .p_manufacturer_data = NULL,
    .service_data_len = 0,
    .p_service_data = NULL,
    .service_uuid_len = sizeof(s_ble_svc_uuid),
    .p_service_uuid = s_ble_svc_uuid,
    .flag = ESP_BLE_ADV_FLAG_GEN_DISC,
};

static esp_ble_adv_data_t s_ble_scan_rsp_data = {
    .set_scan_rsp = true,
    .include_name = true,
    .include_txpower = false,
    .appearance = 0x00,
    .manufacturer_len = 0,
    .p_manufacturer_data = NULL,
    .service_data_len = 0,
    .p_service_data = NULL,
    .service_uuid_len = 0,
    .p_service_uuid = NULL,
    .flag = 0,
};

static esp_ble_adv_params_t s_ble_adv_params = {
    .adv_int_min = 0x20,
    .adv_int_max = 0x40,
    .adv_type = ADV_TYPE_IND,
    .own_addr_type = BLE_ADDR_TYPE_PUBLIC,
    .channel_map = ADV_CHNL_ALL,
    .adv_filter_policy = ADV_FILTER_ALLOW_SCAN_ANY_CON_ANY,
};

static uint8_t compute_xor_cs(const char *buf, size_t len) {
    uint8_t xor_v = 0;
    for (size_t i = 0; i < len; i++) {
        xor_v ^= (uint8_t)buf[i];
    }
    return xor_v;
}

static size_t finalize_signed_frame(char *buf, size_t cap, int prefix_len) {
    if (prefix_len <= 0 || (size_t)prefix_len >= cap || (size_t)(prefix_len + 14) >= cap) {
        ESP_LOGW(TAG, "TX frame truncated or too large (len=%d cap=%u)", prefix_len, (unsigned)cap);
        return 0;
    }
    uint8_t cs = compute_xor_cs(buf, (size_t)prefix_len);
    int tail = snprintf(buf + prefix_len, cap - (size_t)prefix_len, ",\"cs\":\"%02X\"}\r\n", cs);
    if (tail <= 0 || (size_t)(prefix_len + tail) >= cap) {
        return 0;
    }
    return (size_t)(prefix_len + tail);
}

// Executed exclusively from telemetry_tx_task to serialize all SPP/BLE writes
static void send_frame_bytes(const char *data, size_t len, bool is_priority) {
    if (len == 0) {
        return;
    }
    bool spp_conn = atomic_load_explicit(&s_spp_connected, memory_order_acquire);
    uint32_t spp_hdl = atomic_load_explicit(&s_spp_handle, memory_order_acquire);
    bool spp_cong = atomic_load_explicit(&s_spp_congested, memory_order_acquire);
    if (spp_conn && spp_hdl != 0 && (is_priority || !spp_cong)) {
        esp_spp_write(spp_hdl, (int)len, (uint8_t *)data);
    }

    bool notify_on = atomic_load_explicit(&s_ble_notify_enabled, memory_order_acquire);
    bool ble_cong = atomic_load_explicit(&s_ble_congested, memory_order_acquire);
    uint16_t conn_id = atomic_load_explicit(&s_ble_conn_id, memory_order_acquire);
    esp_gatt_if_t gatts_if = (esp_gatt_if_t)atomic_load_explicit(&s_ble_gatts_if, memory_order_acquire);
    uint16_t tx_hdl = atomic_load_explicit(&s_ble_tx_handle, memory_order_acquire);
    // Drop whole non-priority telemetry frame when congested so Android never sees a half-JSON fragment
    if (notify_on && conn_id != 0xFFFF && gatts_if != ESP_GATT_IF_NONE && tx_hdl != 0 && (is_priority || !ble_cong)) {
        uint16_t mtu = atomic_load_explicit(&s_ble_mtu, memory_order_acquire);
        uint16_t chunk_max = (mtu > 3U) ? (mtu - 3U) : 20U;
        size_t offset = 0;
        while (offset < len) {
            size_t remaining = len - offset;
            uint16_t chunk_len = (remaining > chunk_max) ? chunk_max : (uint16_t)remaining;
            esp_err_t err = esp_ble_gatts_send_indicate(
                gatts_if,
                conn_id,
                tx_hdl,
                chunk_len,
                (uint8_t *)(data + offset),
                false
            );
            if (err != ESP_OK) {
                break;
            }
            offset += chunk_len;
        }
    }
}

static void send_ack(const char *cmd, bool ok, const char *err_code) {
    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    int n = 0;
    if (err_code != NULL) {
        n = snprintf(tx, sizeof(tx), "{\"ack\":\"%s\",\"ok\":%s,\"err\":\"%s\",\"ts\":%llu",
                     cmd, ok ? "true" : "false", err_code, (unsigned long long)ts);
    } else {
        n = snprintf(tx, sizeof(tx), "{\"ack\":\"%s\",\"ok\":%s,\"ts\":%llu",
                     cmd, ok ? "true" : "false", (unsigned long long)ts);
    }
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static const char *cmd_err_to_str(metrology_cmd_err_t err) {
    switch (err) {
        case CMD_ERR_HX711_NO_SIGNAL: return "HX711_NO_SIGNAL";
        case CMD_ERR_UNSTABLE_LOAD: return "UNSTABLE_LOAD";
        case CMD_ERR_LOW_ADC_DELTA: return "LOW_ADC_DELTA";
        case CMD_ERR_PROBE_DISCONNECTED: return "PROBE_DISCONNECTED";
        case CMD_ERR_NVS_FAIL: return "NVS_ERROR";
        case CMD_ERR_INVALID_ARG: return "INVALID_CAL_VALUE";
        case CMD_ERR_BUSY: return "BUSY";
        case CMD_ERR_SCALE_OUT_OF_RANGE: return "SCALE_OUT_OF_RANGE";
        case CMD_ERR_OVERLOAD: return "OVERLOAD";
        default: return "UNKNOWN_ERROR";
    }
}

static const char *nvs_status_to_str(uint8_t status) {
    switch (status) {
        case 1: return "OK";
        case 2: return "MIGRATED_V2";
        case 3: return "CRC_RESET";
        case 4: return "SAVE_ERROR";
        default: return "DEFAULTS";
    }
}

static void emit_completed_cmd_ack(void) {
    if (!atomic_load_explicit(&g_metrology_shared.last_cmd_done, memory_order_acquire)) {
        return;
    }
    bool spp_conn = atomic_load_explicit(&s_spp_connected, memory_order_acquire);
    bool spp_cong = atomic_load_explicit(&s_spp_congested, memory_order_acquire);
    bool ble_on = atomic_load_explicit(&s_ble_notify_enabled, memory_order_acquire);
    if (spp_conn && spp_cong && !ble_on) {
        return;
    }
    if (!atomic_exchange_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_acq_rel)) {
        return;
    }
    metrology_cmd_kind_t kind = (metrology_cmd_kind_t)atomic_load_explicit(&g_metrology_shared.last_cmd_kind, memory_order_acquire);
    bool ok = atomic_load_explicit(&g_metrology_shared.last_cmd_ok, memory_order_acquire);
    metrology_cmd_err_t err = (metrology_cmd_err_t)atomic_load_explicit(&g_metrology_shared.last_cmd_err, memory_order_acquire);
    double scale = (double)atomic_load_explicit(&g_metrology_shared.last_cal_scale_micro, memory_order_acquire) / 1000000.0;
    int32_t zero_v = atomic_load_explicit(&g_metrology_shared.last_cal_zero_val, memory_order_acquire);
    float t_off = (float)atomic_load_explicit(&g_metrology_shared.last_cal_toff_centic, memory_order_acquire) / 100.0f;
    uint32_t cal_flags = atomic_load_explicit(&g_metrology_shared.last_cal_flags, memory_order_acquire);
    uint32_t cal_count = atomic_load_explicit(&g_metrology_shared.last_cal_count, memory_order_acquire);
    uint8_t nvs_st = atomic_load_explicit(&g_metrology_shared.last_nvs_status, memory_order_acquire);

    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    int n = 0;

    if (!ok) {
        const char *name = (kind == CMD_ACK_CAL_ZERO) ? "CAL_ZERO" :
                           (kind == CMD_ACK_CAL_SPAN) ? "CAL" :
                           (kind == CMD_ACK_CAL_TEMP) ? "CAL_TEMP" :
                           (kind == CMD_ACK_SET_LOADCELL) ? "SET_LOADCELL" :
                           (kind == CMD_ACK_FACTORY_RESET) ? "FACTORY_RESET" : "TARE";
        send_ack(name, false, cmd_err_to_str(err));
        return;
    }

    switch (kind) {
        case CMD_ACK_TARE:
            send_ack("TARE", true, NULL);
            return;
        case CMD_ACK_CAL_ZERO:
            n = snprintf(tx, sizeof(tx),
                         "{\"ack\":\"CAL_ZERO\",\"ok\":true,\"zero\":%ld,\"cal_flags\":%lu,\"cal_cnt\":%lu,\"nvs\":\"%s\",\"ts\":%llu",
                         (long)zero_v, (unsigned long)cal_flags, (unsigned long)cal_count,
                         nvs_status_to_str(nvs_st), (unsigned long long)ts);
            break;
        case CMD_ACK_CAL_SPAN:
            n = snprintf(tx, sizeof(tx),
                         "{\"ack\":\"CAL\",\"ok\":true,\"scale\":%.4f,\"cal_flags\":%lu,\"cal_cnt\":%lu,\"nvs\":\"%s\",\"ts\":%llu",
                         scale, (unsigned long)cal_flags, (unsigned long)cal_count,
                         nvs_status_to_str(nvs_st), (unsigned long long)ts);
            break;
        case CMD_ACK_CAL_TEMP:
            n = snprintf(tx, sizeof(tx),
                         "{\"ack\":\"CAL_TEMP\",\"ok\":true,\"t_off\":%.2f,\"cal_flags\":%lu,\"cal_cnt\":%lu,\"nvs\":\"%s\",\"ts\":%llu",
                         (double)t_off, (unsigned long)cal_flags, (unsigned long)cal_count,
                         nvs_status_to_str(nvs_st), (unsigned long long)ts);
            break;
        case CMD_ACK_SET_LOADCELL: {
            metrology_snapshot_t snap;
            metrology_read_snapshot(&snap);
            n = snprintf(tx, sizeof(tx),
                         "{\"ack\":\"SET_LOADCELL\",\"ok\":true,\"lc_type\":%u,\"cap_g\":%.1f,\"res_g\":%.3f,\"flt\":%u,\"azt_g\":%.3f,\"dz_g\":%.3f,\"k_temp\":%.4f,\"nvs\":\"%s\",\"ts\":%llu",
                         (unsigned)snap.loadcell_type, (double)snap.capacity_g, (double)snap.readability_g,
                         (unsigned)snap.filter_preset, (double)snap.azt_band_g, (double)snap.zero_deadband_g,
                         (double)snap.thermal_drift_coeff, nvs_status_to_str(nvs_st), (unsigned long long)ts);
            break;
        }
        case CMD_ACK_FACTORY_RESET:
            send_ack("FACTORY_RESET", true, NULL);
            return;
        default:
            return;
    }
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static void send_ping_ack(void) {
    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    uint32_t uptime_s = (uint32_t)(ts / 1000ULL);
    uint32_t rate = atomic_load_explicit(&s_stream_rate_hz, memory_order_acquire);
    uint32_t heap = esp_get_free_heap_size();
    int n = snprintf(tx, sizeof(tx),
                     "{\"ack\":\"PING\",\"ok\":true,\"uptime_s\":%lu,\"rate_hz\":%lu,\"heap_free\":%lu,\"ts\":%llu",
                     (unsigned long)uptime_s,
                     (unsigned long)rate,
                     (unsigned long)heap,
                     (unsigned long long)ts);
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static void reset_v1_1_overrides(void) {
    atomic_store_explicit(&s_stream_rate_hz, 20, memory_order_release);
    atomic_store_explicit(&s_bt_led_mode, LED_MODE_IDLE, memory_order_release);
    atomic_store_explicit(&s_temp_led_mode, LED_MODE_IDLE, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.led_temp_override, false, memory_order_release);
}

static void send_sys_info(void) {
    metrology_snapshot_t snap;
    metrology_read_snapshot(&snap);
    const esp_partition_t *running = esp_ota_get_running_partition();
    const char *part_label = running ? running->label : "unknown";
    bool temp_ok = atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire);
    uint32_t rate = atomic_load_explicit(&s_stream_rate_hz, memory_order_acquire);
    uint32_t heap = esp_get_free_heap_size();
    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    int n = snprintf(tx, sizeof(tx),
                     "{\"ack\":\"SYS_INFO\",\"ok\":true,\"fw\":\"%s\",\"name\":\"%s\",\"btn\":true,\"cal\":%s,\"hx711\":%s,\"temp_ok\":%s,\"rate_hz\":%lu,\"heap_free\":%lu,\"raw\":%ld,\"zero\":%ld,\"scale\":%.4f,\"t_off\":%.2f,\"nvs\":\"%s\",\"cap_g\":%.0f,\"lc_type\":%u,\"flt\":%u,\"sps\":%.1f,\"rms_g\":%.3f,\"ovl\":%s,\"sat\":%s,\"part\":\"%s\",\"ts\":%llu",
                     FW_VERSION,
                     DEVICE_NAME,
                     snap.calibrated ? "true" : "false",
                     snap.hx711_ok ? "true" : "false",
                     temp_ok ? "true" : "false",
                     (unsigned long)rate,
                     (unsigned long)heap,
                     (long)snap.raw_adc,
                     (long)snap.zero_offset,
                     (double)snap.scale_factor,
                     (double)snap.temp_offset_c,
                     nvs_status_to_str(snap.nvs_status),
                     (double)snap.capacity_g,
                     (unsigned)snap.loadcell_type,
                     (unsigned)snap.filter_preset,
                     (double)snap.sps_hz,
                     (double)snap.noise_rms_g,
                     snap.overload ? "true" : "false",
                     snap.saturated ? "true" : "false",
                     part_label,
                     (unsigned long long)ts);
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static void send_cal_status(void) {
    metrology_snapshot_t snap;
    metrology_read_snapshot(&snap);
    bool temp_ok = atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire);
    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    int n = snprintf(tx, sizeof(tx),
                     "{\"ack\":\"CAL_STATUS\",\"ok\":true,\"nvs\":\"%s\",\"cal_flags\":%lu,\"cal_cnt\":%lu,\"zero\":%ld,\"scale\":%.4f,\"t_ref\":%.1f,\"t_off\":%.2f,\"k_temp\":%.4f,\"cap_g\":%.0f,\"res_g\":%.3f,\"lc_type\":%u,\"flt\":%u,\"azt_g\":%.3f,\"dz_g\":%.3f,\"ovl_pct\":%.0f,\"mv_v\":%.2f,\"ref_g\":%.1f,\"sps\":%.1f,\"rms_g\":%.3f,\"p2p\":%ld,\"raw\":%ld,\"hx711\":%s,\"temp_ok\":%s,\"ovl\":%s,\"sat\":%s,\"ts\":%llu",
                     nvs_status_to_str(snap.nvs_status),
                     (unsigned long)snap.cal_flags,
                     (unsigned long)snap.cal_count,
                     (long)snap.zero_offset,
                     (double)snap.scale_factor,
                     (double)snap.temp_cal_ref,
                     (double)snap.temp_offset_c,
                     (double)snap.thermal_drift_coeff,
                     (double)snap.capacity_g,
                     (double)snap.readability_g,
                     (unsigned)snap.loadcell_type,
                     (unsigned)snap.filter_preset,
                     (double)snap.azt_band_g,
                     (double)snap.zero_deadband_g,
                     (double)snap.overload_pct,
                     (double)snap.rated_mv_per_v,
                     (double)snap.ref_mass_g,
                     (double)snap.sps_hz,
                     (double)snap.noise_rms_g,
                     (long)snap.p2p_adc,
                     (long)snap.raw_adc,
                     snap.hx711_ok ? "true" : "false",
                     temp_ok ? "true" : "false",
                     snap.overload ? "true" : "false",
                     snap.saturated ? "true" : "false",
                     (unsigned long long)ts);
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static bool is_json_object_trimmed(const char *line) {
    if (line == NULL) return false;
    while (*line == ' ' || *line == '\t') line++;
    if (*line != '{') return false;
    size_t len = strlen(line);
    while (len > 0 && (line[len - 1] == ' ' || line[len - 1] == '\t')) len--;
    return len >= 2 && line[len - 1] == '}';
}

static const char *find_json_key_value(const char *line, const char *key) {
    if (!is_json_object_trimmed(line) || key == NULL) return NULL;
    char pattern[32];
    int plen = snprintf(pattern, sizeof(pattern), "\"%s\"", key);
    if (plen <= 0 || (size_t)plen >= sizeof(pattern)) return NULL;

    const char *p = line;
    while ((p = strstr(p, pattern)) != NULL) {
        // Ensure key is preceded by object/pair delimiter ('{' or ',') outside a string value
        const char *before = p;
        while (before > line && (before[-1] == ' ' || before[-1] == '\t')) before--;
        bool valid_before = (before > line && (before[-1] == '{' || before[-1] == ','));

        const char *after = p + plen;
        while (*after == ' ' || *after == '\t') after++;
        if (valid_before && *after == ':') {
            after++;
            while (*after == ' ' || *after == '\t') after++;
            return after;
        }
        p += (size_t)plen;
    }
    return NULL;
}

static bool extract_json_string_field(const char *line, const char *key, char *out, size_t out_cap) {
    const char *p = find_json_key_value(line, key);
    if (p == NULL || *p != '"') {
        return false;
    }
    p++;
    size_t idx = 0;
    while (*p != '\0' && *p != '"') {
        if (*p == '\\' || (unsigned char)*p < 0x20U) {
            return false; // Reject escapes & control chars in command strings
        }
        if (idx + 1 < out_cap) {
            out[idx++] = *p;
        } else {
            return false; // Reject oversized field value
        }
        p++;
    }
    out[idx] = '\0';
    return (*p == '"') && (idx > 0);
}

static bool extract_json_float_field(const char *line, const char *key, float *out_val) {
    const char *p = find_json_key_value(line, key);
    if (p == NULL) {
        return false;
    }
    if (*p == '\0' || (*p != '-' && *p != '+' && !isdigit((unsigned char)*p))) {
        return false;
    }
    char *endptr = NULL;
    float parsed = strtof(p, &endptr);
    if (endptr == p || !isfinite(parsed)) {
        return false;
    }
    while (*endptr == ' ' || *endptr == '\t') endptr++;
    if (*endptr != ',' && *endptr != '}') {
        return false; // Reject trailing garbage like "100abc"
    }
    *out_val = parsed;
    return true;
}

static void handle_command_line(const char *line) {
    char cmd[32];
    if (!extract_json_string_field(line, "cmd", cmd, sizeof(cmd))) {
        send_ack("UNKNOWN", false, "MALFORMED_CMD");
        return;
    }

    if (strcmp(cmd, "TARE") == 0) {
        if (atomic_load_explicit(&g_metrology_shared.cmd_tare, memory_order_acquire)) {
            send_ack("TARE", false, "BUSY");
        } else {
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_tare, true, memory_order_release);
        }
    } else if (strcmp(cmd, "CAL_ZERO") == 0) {
        if (atomic_load_explicit(&g_metrology_shared.cal_burst_active, memory_order_acquire)) {
            send_ack("CAL_ZERO", false, "BUSY");
        } else {
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_cal_zero, true, memory_order_release);
        }
    } else if (strcmp(cmd, "CAL_TEMP") == 0) {
        float ref_c = 0.0f;
        if (!extract_json_float_field(line, "val", &ref_c)) {
            send_ack("CAL_TEMP", false, "MISSING_OR_INVALID_VAL");
        } else if (ref_c < -55.0f || ref_c > 150.0f) {
            send_ack("CAL_TEMP", false, "INVALID_TEMP_RANGE");
        } else {
            atomic_store_explicit(&g_metrology_shared.cal_temp_centic, (int32_t)lroundf(ref_c * 100.0f), memory_order_release);
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_cal_temp, true, memory_order_release);
        }
    } else if (strcmp(cmd, "CAL") == 0) {
        float ref_g = 0.0f;
        if (atomic_load_explicit(&g_metrology_shared.cal_burst_active, memory_order_acquire)) {
            send_ack("CAL", false, "BUSY");
        } else if (!extract_json_float_field(line, "val", &ref_g)) {
            send_ack("CAL", false, "MISSING_OR_INVALID_VAL");
        } else if (ref_g <= 0.0f || ref_g > 500000.0f) {
            send_ack("CAL", false, "INVALID_CAL_VALUE");
        } else {
            atomic_store_explicit(&g_metrology_shared.cal_target_centig, (int32_t)lroundf(ref_g * 100.0f), memory_order_release);
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_cal, true, memory_order_release);
        }
    } else if (strcmp(cmd, "CAL_STATUS") == 0) {
        send_cal_status();
    } else if (strcmp(cmd, "SET_LOADCELL") == 0) {
        if (atomic_load_explicit(&g_metrology_shared.cal_burst_active, memory_order_acquire) ||
            atomic_load_explicit(&g_metrology_shared.cmd_set_loadcell, memory_order_acquire)) {
            send_ack("SET_LOADCELL", false, "BUSY");
        } else {
            loadcell_cmd_cfg_t cfg;
            memset(&cfg, 0, sizeof(cfg));
            float lc_type_f = 1.0f;
            float cap_g = 5000.0f;
            if (!extract_json_float_field(line, "type", &lc_type_f) ||
                !extract_json_float_field(line, "cap_g", &cap_g)) {
                send_ack("SET_LOADCELL", false, "MISSING_LOADCELL_ARGS");
            } else {
                int lc_type = (int)lroundf(lc_type_f);
                if (lc_type < 0 || lc_type > 5 || cap_g < 50.0f || cap_g > 500000.0f) {
                    send_ack("SET_LOADCELL", false, "INVALID_CAL_VALUE");
                } else {
                    cfg.loadcell_type = (uint8_t)lc_type;
                    cfg.capacity_g = cap_g;
                    float preset_f = 0.0f;
                    cfg.use_preset_defaults = extract_json_float_field(line, "preset", &preset_f) ? (preset_f > 0.5f) : true;
                    float v = 0.0f;
                    if (extract_json_float_field(line, "flt", &v)) {
                        int flt = (int)lroundf(v);
                        if (flt >= 0 && flt <= 2) {
                            cfg.has_filter_preset = true;
                            cfg.filter_preset = (uint8_t)flt;
                        }
                    }
                    if (extract_json_float_field(line, "res_g", &v)) {
                        cfg.has_readability = true;
                        cfg.readability_g = v;
                    }
                    if (extract_json_float_field(line, "azt_g", &v)) {
                        cfg.has_azt = true;
                        cfg.azt_band_g = v;
                    }
                    if (extract_json_float_field(line, "dz_g", &v)) {
                        cfg.has_deadband = true;
                        cfg.zero_deadband_g = v;
                    }
                    if (extract_json_float_field(line, "k_temp", &v)) {
                        cfg.has_k_temp = true;
                        cfg.thermal_drift_coeff = v;
                    }
                    if (extract_json_float_field(line, "ovl_pct", &v)) {
                        cfg.has_overload_pct = true;
                        cfg.overload_pct = v;
                    }
                    if (extract_json_float_field(line, "mv_v", &v)) {
                        cfg.has_mv_per_v = true;
                        cfg.rated_mv_per_v = v;
                    }
                    g_metrology_shared.pending_lc_cfg = cfg;
                    atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
                    atomic_store_explicit(&g_metrology_shared.cmd_set_loadcell, true, memory_order_release);
                }
            }
        }
    } else if (strcmp(cmd, "FACTORY_RESET") == 0) {
        int64_t now_us = esp_timer_get_time();
        if (s_last_factory_reset_us > 0 && (now_us - s_last_factory_reset_us) < 1000000LL) {
            send_ack("FACTORY_RESET", false, "RATE_LIMITED");
        } else {
            s_last_factory_reset_us = now_us;
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_factory_reset, true, memory_order_release);
        }
    } else if (strcmp(cmd, "PING") == 0) {
        send_ping_ack();
    } else if (strcmp(cmd, "STREAM_RATE") == 0) {
        float hz_f = 20.0f;
        if (!extract_json_float_field(line, "hz", &hz_f)) {
            send_ack("STREAM_RATE", false, "MISSING_HZ");
        } else {
            int hz = (int)lroundf(hz_f);
            if (hz == 5 || hz == 10 || hz == 20) {
                atomic_store_explicit(&s_stream_rate_hz, (uint8_t)hz, memory_order_release);
                char tx[TX_FRAME_BUF_SIZE];
                uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
                int n = snprintf(tx, sizeof(tx), "{\"ack\":\"STREAM_RATE\",\"ok\":true,\"rate_hz\":%d,\"ts\":%llu",
                                 hz, (unsigned long long)ts);
                send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
            } else {
                send_ack("STREAM_RATE", false, "UNSUPPORTED_HZ");
            }
        }
    } else if (strcmp(cmd, "LED_PULSE") == 0) {
        char target[16];
        char mode_str[16];
        if (!extract_json_string_field(line, "target", target, sizeof(target)) ||
            !extract_json_string_field(line, "mode", mode_str, sizeof(mode_str))) {
            send_ack("LED_PULSE", false, "MISSING_LED_ARGS");
        } else {
            ai_led_mode_t m = LED_MODE_IDLE;
            if (strcmp(mode_str, "LISTEN") == 0) m = LED_MODE_LISTEN;
            else if (strcmp(mode_str, "THINK") == 0) m = LED_MODE_THINK;
            else if (strcmp(mode_str, "ALERT") == 0) m = LED_MODE_ALERT;
            if (strcmp(target, "BT") == 0) {
                atomic_store_explicit(&s_bt_led_mode, (uint8_t)m, memory_order_release);
                send_ack("LED_PULSE", true, NULL);
            } else if (strcmp(target, "TEMP") == 0) {
                atomic_store_explicit(&s_temp_led_mode, (uint8_t)m, memory_order_release);
                atomic_store_explicit(&g_metrology_shared.led_temp_override, (m != LED_MODE_IDLE), memory_order_release);
                send_ack("LED_PULSE", true, NULL);
            } else {
                send_ack("LED_PULSE", false, "INVALID_LED_TARGET");
            }
        }
    } else if (strcmp(cmd, "SYS_INFO") == 0) {
        send_sys_info();
    } else if (strcmp(cmd, "OTA_CONFIRM") == 0) {
        esp_err_t err = esp_ota_mark_app_valid_cancel_rollback();
        s_ota_confirmed = (err == ESP_OK);
        send_ack("OTA_CONFIRM", err == ESP_OK, (err == ESP_OK) ? NULL : "OTA_CONFIRM_FAILED");
    } else if (strcmp(cmd, "OTA_BEGIN") == 0) {
        send_ack("OTA_BEGIN", false, "OTA_STREAM_NOT_IMPLEMENTED");
    } else {
        send_ack("UNKNOWN", false, "UNSUPPORTED_CMD");
    }
}

static void feed_rx_bytes(rx_line_acc_t *acc, const uint8_t *data, uint16_t len) {
    for (uint16_t i = 0; i < len; i++) {
        char ch = (char)data[i];
        if (ch == '\r') {
            continue;
        }
        if (ch == '\n') {
            if (!acc->overflow && acc->len > 0 && s_cmd_queue != NULL) {
                acc->buf[acc->len] = '\0';
                xQueueSend(s_cmd_queue, acc->buf, 0);
            }
            acc->len = 0;
            acc->overflow = false;
        } else if (acc->overflow) {
            continue; // Discard remainder of oversized line until '\n'
        } else if (acc->len + 1 < RX_LINE_BUF_SIZE) {
            acc->buf[acc->len++] = ch;
        } else {
            acc->len = 0;
            acc->overflow = true;
        }
    }
}

static void update_bt_led(void) {
    bool spp_conn = atomic_load_explicit(&s_spp_connected, memory_order_acquire);
    uint16_t ble_conn = atomic_load_explicit(&s_ble_conn_id, memory_order_acquire);
    if (!spp_conn && ble_conn == 0xFFFF) {
        reset_v1_1_overrides();
        gpio_set_level(PIN_LED_BT_STATUS, 0);
        return;
    }
    gpio_set_level(PIN_LED_BT_STATUS, 1);
}

static void service_ai_led_patterns(uint64_t now_ms) {
    uint8_t btn_pat = atomic_load_explicit(&g_metrology_shared.btn_led_pattern, memory_order_acquire);
    if (btn_pat != 0) {
        uint32_t start = atomic_load_explicit(&g_metrology_shared.btn_led_start_ms, memory_order_acquire);
        uint32_t elapsed = (uint32_t)now_ms - start;
        if (btn_pat == 1) { // SHORT: single 120ms flash
            if (elapsed < 120U) { gpio_set_level(PIN_LED_BT_STATUS, 1); return; }
        } else if (btn_pat == 2) { // DOUBLE: two 90ms flashes
            if (elapsed < 300U) {
                bool on = (elapsed < 90U) || (elapsed >= 180U && elapsed < 270U);
                gpio_set_level(PIN_LED_BT_STATUS, on ? 1 : 0);
                return;
            }
        } else if (btn_pat == 3) { // LONG: 350ms solid flash
            if (elapsed < 350U) { gpio_set_level(PIN_LED_BT_STATUS, 1); return; }
        }
        atomic_store_explicit(&g_metrology_shared.btn_led_pattern, 0, memory_order_release);
        update_bt_led();
    }

    bool spp_conn = atomic_load_explicit(&s_spp_connected, memory_order_acquire);
    uint16_t ble_conn = atomic_load_explicit(&s_ble_conn_id, memory_order_acquire);
    if (spp_conn || ble_conn != 0xFFFF) {
        ai_led_mode_t bm = (ai_led_mode_t)atomic_load_explicit(&s_bt_led_mode, memory_order_acquire);
        if (bm == LED_MODE_LISTEN) {
            gpio_set_level(PIN_LED_BT_STATUS, ((now_ms / 250ULL) & 1ULL) ? 1 : 0);
        } else if (bm == LED_MODE_THINK) {
            gpio_set_level(PIN_LED_BT_STATUS, ((now_ms / 500ULL) & 1ULL) ? 1 : 0);
        } else if (bm == LED_MODE_ALERT) {
            gpio_set_level(PIN_LED_BT_STATUS, ((now_ms / 100ULL) & 1ULL) ? 1 : 0);
        } else {
            gpio_set_level(PIN_LED_BT_STATUS, 1);
        }
    }
    if (atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) {
        ai_led_mode_t tm = (ai_led_mode_t)atomic_load_explicit(&s_temp_led_mode, memory_order_acquire);
        uint64_t period = (tm == LED_MODE_ALERT) ? 100ULL : (tm == LED_MODE_LISTEN) ? 250ULL : 500ULL;
        gpio_set_level(PIN_LED_TEMP_PROBE, ((now_ms / period) & 1ULL) ? 1 : 0);
    }
}

static void emit_pending_button_event(void) {
    uint8_t evt = atomic_exchange_explicit(&g_metrology_shared.pending_btn_event, 0, memory_order_acq_rel);
    if (evt == BTN_EVT_NONE) {
        return;
    }
    if (evt == BTN_EVT_LONG) {
        bool spp_conn = atomic_load_explicit(&s_spp_connected, memory_order_acquire);
        uint16_t ble_conn = atomic_load_explicit(&s_ble_conn_id, memory_order_acquire);
        if (!spp_conn && ble_conn == 0xFFFF) {
            esp_bt_gap_set_scan_mode(ESP_BT_CONNECTABLE, ESP_BT_GENERAL_DISCOVERABLE);
            esp_ble_gap_start_advertising(&s_ble_adv_params);
        }
    }
    const char *act = (evt == BTN_EVT_SHORT) ? "SHORT" :
                      (evt == BTN_EVT_DOUBLE) ? "DOUBLE" : "LONG";
    char tx[TX_FRAME_BUF_SIZE];
    uint64_t ts = (uint64_t)(esp_timer_get_time() / 1000LL);
    int n = snprintf(tx, sizeof(tx),
                     "{\"ack\":\"BTN\",\"ok\":true,\"act\":\"%s\",\"ts\":%llu",
                     act, (unsigned long long)ts);
    send_frame_bytes(tx, finalize_signed_frame(tx, sizeof(tx), n), true);
}

static void spp_cb(esp_spp_cb_event_t event, esp_spp_cb_param_t *param) {
    switch (event) {
        case ESP_SPP_INIT_EVT:
            esp_bt_gap_set_device_name(DEVICE_NAME);
            esp_bt_gap_set_scan_mode(ESP_BT_CONNECTABLE, ESP_BT_GENERAL_DISCOVERABLE);
            esp_spp_start_srv(ESP_SPP_SEC_NONE, ESP_SPP_ROLE_SLAVE, 0, "ScaleSamHL32DSPP");
            break;
        case ESP_SPP_SRV_OPEN_EVT:
            atomic_store_explicit(&s_spp_handle, param->srv_open.handle, memory_order_release);
            atomic_store_explicit(&s_spp_congested, false, memory_order_release);
            atomic_store_explicit(&s_spp_connected, true, memory_order_release);
            esp_bt_gap_set_qos(param->srv_open.rem_bda, 40); // 25ms max poll interval to avoid sniff stalls
            esp_bt_gap_set_scan_mode(ESP_BT_NON_CONNECTABLE, ESP_BT_NON_DISCOVERABLE);
            update_bt_led();
            break;
        case ESP_SPP_CLOSE_EVT:
            atomic_store_explicit(&s_spp_connected, false, memory_order_release);
            atomic_store_explicit(&s_spp_congested, false, memory_order_release);
            atomic_store_explicit(&s_spp_handle, 0, memory_order_release);
            s_spp_rx.len = 0;
            s_spp_rx.overflow = false;
            esp_bt_gap_set_scan_mode(ESP_BT_CONNECTABLE, ESP_BT_GENERAL_DISCOVERABLE);
            update_bt_led();
            break;
        case ESP_SPP_CONG_EVT:
            atomic_store_explicit(&s_spp_congested, param->cong.cong, memory_order_release);
            break;
        case ESP_SPP_WRITE_EVT:
            atomic_store_explicit(
                &s_spp_congested,
                (param->write.status != ESP_SPP_SUCCESS) || param->write.cong,
                memory_order_release
            );
            break;
        case ESP_SPP_DATA_IND_EVT:
            feed_rx_bytes(&s_spp_rx, param->data_ind.data, param->data_ind.len);
            break;
        default:
            break;
    }
}

static void gap_ble_cb(esp_gap_ble_cb_event_t event, esp_ble_gap_cb_param_t *param) {
    (void)param;
    switch (event) {
        case ESP_GAP_BLE_ADV_DATA_SET_COMPLETE_EVT: {
            uint8_t prev = atomic_fetch_and_explicit(&s_adv_config_done, (uint8_t)~0x01U, memory_order_acq_rel);
            if ((prev & (uint8_t)~0x01U) == 0U) {
                esp_ble_gap_start_advertising(&s_ble_adv_params);
            }
            break;
        }
        case ESP_GAP_BLE_SCAN_RSP_DATA_SET_COMPLETE_EVT: {
            uint8_t prev = atomic_fetch_and_explicit(&s_adv_config_done, (uint8_t)~0x02U, memory_order_acq_rel);
            if ((prev & (uint8_t)~0x02U) == 0U) {
                esp_ble_gap_start_advertising(&s_ble_adv_params);
            }
            break;
        }
        default:
            break;
    }
}

static void gatts_cb(esp_gatts_cb_event_t event, esp_gatt_if_t gatts_if, esp_ble_gatts_cb_param_t *param) {
    switch (event) {
        case ESP_GATTS_REG_EVT: {
            atomic_store_explicit(&s_ble_gatts_if, (uint16_t)gatts_if, memory_order_release);
            esp_ble_gap_set_device_name(DEVICE_NAME);
            atomic_store_explicit(&s_adv_config_done, 0x03U, memory_order_release);
            esp_ble_gap_config_adv_data(&s_ble_adv_data);
            esp_ble_gap_config_adv_data(&s_ble_scan_rsp_data);

            esp_gatt_srvc_id_t svc_id = {
                .is_primary = true,
                .id = {.inst_id = 0, .uuid = {.len = ESP_UUID_LEN_128}},
            };
            memcpy(svc_id.id.uuid.uuid.uuid128, s_ble_svc_uuid, 16);
            esp_ble_gatts_create_service(gatts_if, &svc_id, 10);
            break;
        }
        case ESP_GATTS_CREATE_EVT: {
            uint16_t svc_hdl = param->create.service_handle;
            atomic_store_explicit(&s_ble_svc_handle, svc_hdl, memory_order_release);
            esp_ble_gatts_start_service(svc_hdl);

            esp_bt_uuid_t tx_uuid = {.len = ESP_UUID_LEN_128};
            memcpy(tx_uuid.uuid.uuid128, BLE_TX_UUID, 16);
            esp_ble_gatts_add_char(svc_hdl, &tx_uuid, ESP_GATT_PERM_READ,
                                   ESP_GATT_CHAR_PROP_BIT_READ | ESP_GATT_CHAR_PROP_BIT_NOTIFY, NULL, NULL);

            esp_bt_uuid_t rx_uuid = {.len = ESP_UUID_LEN_128};
            memcpy(rx_uuid.uuid.uuid128, BLE_RX_UUID, 16);
            esp_ble_gatts_add_char(svc_hdl, &rx_uuid, ESP_GATT_PERM_WRITE,
                                   ESP_GATT_CHAR_PROP_BIT_WRITE | ESP_GATT_CHAR_PROP_BIT_WRITE_NR, NULL, NULL);
            break;
        }
        case ESP_GATTS_ADD_CHAR_EVT:
            if (param->add_char.char_uuid.len == ESP_UUID_LEN_128 &&
                memcmp(param->add_char.char_uuid.uuid.uuid128, BLE_TX_UUID, 16) == 0) {
                atomic_store_explicit(&s_ble_tx_handle, param->add_char.attr_handle, memory_order_release);
                esp_bt_uuid_t cccd_uuid = {.len = ESP_UUID_LEN_16, .uuid = {.uuid16 = ESP_GATT_UUID_CHAR_CLIENT_CONFIG}};
                esp_ble_gatts_add_char_descr(
                    atomic_load_explicit(&s_ble_svc_handle, memory_order_acquire),
                    &cccd_uuid,
                    ESP_GATT_PERM_READ | ESP_GATT_PERM_WRITE,
                    NULL,
                    NULL
                );
            } else if (param->add_char.char_uuid.len == ESP_UUID_LEN_128 &&
                       memcmp(param->add_char.char_uuid.uuid.uuid128, BLE_RX_UUID, 16) == 0) {
                atomic_store_explicit(&s_ble_rx_handle, param->add_char.attr_handle, memory_order_release);
            }
            break;
        case ESP_GATTS_ADD_CHAR_DESCR_EVT:
            if (param->add_char_descr.descr_uuid.len == ESP_UUID_LEN_16 &&
                param->add_char_descr.descr_uuid.uuid.uuid16 == ESP_GATT_UUID_CHAR_CLIENT_CONFIG) {
                atomic_store_explicit(&s_ble_tx_cccd_handle, param->add_char_descr.attr_handle, memory_order_release);
            }
            break;
        case ESP_GATTS_MTU_EVT:
            if (param->mtu.mtu >= 23) {
                atomic_store_explicit(&s_ble_mtu, param->mtu.mtu, memory_order_release);
            }
            break;
        case ESP_GATTS_CONNECT_EVT: {
            atomic_store_explicit(&s_ble_mtu, 23, memory_order_release);
            atomic_store_explicit(&s_ble_notify_enabled, false, memory_order_release);
            atomic_store_explicit(&s_ble_congested, false, memory_order_release);
            atomic_store_explicit(&s_ble_conn_id, param->connect.conn_id, memory_order_release);
            esp_ble_conn_update_params_t conn_params = {0};
            memcpy(conn_params.bda, param->connect.remote_bda, sizeof(esp_bd_addr_t));
            conn_params.min_int = 0x06; // 7.5 ms
            conn_params.max_int = 0x0C; // 15 ms
            conn_params.latency = 0;
            conn_params.timeout = 400;  // 4.0 s supervision timeout
            esp_ble_gap_update_conn_params(&conn_params);
            update_bt_led();
            break;
        }
        case ESP_GATTS_CONGEST_EVT:
            atomic_store_explicit(&s_ble_congested, param->congest.congested, memory_order_release);
            break;
        case ESP_GATTS_DISCONNECT_EVT:
            atomic_store_explicit(&s_ble_conn_id, 0xFFFF, memory_order_release);
            atomic_store_explicit(&s_ble_notify_enabled, false, memory_order_release);
            atomic_store_explicit(&s_ble_congested, false, memory_order_release);
            atomic_store_explicit(&s_ble_mtu, 23, memory_order_release);
            s_ble_rx.len = 0;
            s_ble_rx.overflow = false;
            update_bt_led();
            esp_ble_gap_start_advertising(&s_ble_adv_params);
            break;
        case ESP_GATTS_WRITE_EVT: {
            uint16_t cccd_hdl = atomic_load_explicit(&s_ble_tx_cccd_handle, memory_order_acquire);
            uint16_t rx_hdl = atomic_load_explicit(&s_ble_rx_handle, memory_order_acquire);
            if (!param->write.is_prep) {
                if (param->write.handle == cccd_hdl && param->write.len == 2) {
                    uint16_t descr_val = (uint16_t)param->write.value[0] | ((uint16_t)param->write.value[1] << 8);
                    atomic_store_explicit(&s_ble_notify_enabled, (descr_val == 0x0001U), memory_order_release);
                } else if (param->write.handle == rx_hdl && param->write.len > 0) {
                    feed_rx_bytes(&s_ble_rx, param->write.value, param->write.len);
                }
            }
            if (param->write.need_rsp) {
                esp_ble_gatts_send_response(gatts_if, param->write.conn_id, param->write.trans_id, ESP_GATT_OK, NULL);
            }
            break;
        }
        default:
            break;
    }
}

static esp_err_t init_bluetooth_dual_mode(void) {
    esp_bt_controller_config_t bt_cfg = BT_CONTROLLER_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_bt_controller_init(&bt_cfg));
    ESP_ERROR_CHECK(esp_bt_controller_enable(ESP_BT_MODE_BTDM));
    ESP_ERROR_CHECK(esp_bluedroid_init());
    ESP_ERROR_CHECK(esp_bluedroid_enable());
    esp_bredr_tx_power_set(ESP_PWR_LVL_N3, ESP_PWR_LVL_P3);

    esp_bt_io_cap_t iocap = ESP_BT_IO_CAP_NONE;
    esp_bt_gap_set_security_param(ESP_BT_SP_IOCAP_MODE, &iocap, sizeof(uint8_t));

    ESP_ERROR_CHECK(esp_spp_register_callback(spp_cb));
    esp_spp_cfg_t spp_cfg = {.mode = ESP_SPP_MODE_CB, .enable_l2cap_ertm = true};
    ESP_ERROR_CHECK(esp_spp_enhanced_init(&spp_cfg));

    ESP_ERROR_CHECK(esp_ble_gap_register_callback(gap_ble_cb));
    ESP_ERROR_CHECK(esp_ble_gatts_register_callback(gatts_cb));
    ESP_ERROR_CHECK(esp_ble_gatts_app_register(0));
    ESP_ERROR_CHECK(esp_ble_gatt_set_local_mtu(128));
    return ESP_OK;
}

static void telemetry_tx_task(void *arg) {
    (void)arg;
    s_cmd_queue = xQueueCreate(CMD_QUEUE_LEN, RX_LINE_BUF_SIZE);
    configASSERT(s_cmd_queue != NULL);

    ESP_ERROR_CHECK(esp_task_wdt_add(NULL));
    ESP_ERROR_CHECK(init_bluetooth_dual_mode());

    TickType_t last_wake = xTaskGetTickCount();
    const int64_t boot_us = esp_timer_get_time();
    char tx[TX_FRAME_BUF_SIZE];
    char rx_cmd[RX_LINE_BUF_SIZE];

    while (1) {
        esp_task_wdt_reset();

        emit_completed_cmd_ack();
        emit_pending_button_event();

        // Drain queued commands without clobbering a still-pending ACK
        if (xQueueReceive(s_cmd_queue, rx_cmd, 0) == pdTRUE) {
            handle_command_line(rx_cmd);
        }

        // OTA pending verification check: wait up to 10s for host OTA_CONFIRM
        if (!s_ota_confirmed && (esp_timer_get_time() - boot_us) > 10000000LL) {
            const esp_partition_t *running = esp_ota_get_running_partition();
            esp_ota_img_states_t ota_state = ESP_OTA_IMG_UNDEFINED;
            if (running && esp_ota_get_state_partition(running, &ota_state) == ESP_OK &&
                ota_state == ESP_OTA_IMG_PENDING_VERIFY) {
                ESP_LOGW(TAG, "OTA handshake timeout (10s); rolling back");
                esp_ota_mark_app_invalid_rollback_and_reboot();
            }
            s_ota_confirmed = true;
        }

        metrology_snapshot_t snap;
        metrology_read_snapshot(&snap);

        bool temp_ok = atomic_load_explicit(&g_metrology_shared.temp_available, memory_order_acquire);
        int32_t temp_mc = atomic_load_explicit(&g_metrology_shared.temp_millic, memory_order_acquire);

        int prefix_len = 0;
        if (temp_ok) {
            double calibrated_c = ((double)temp_mc / 1000.0) + (double)snap.temp_offset_c;
            prefix_len = snprintf(tx, sizeof(tx),
                                  "{\"w\":%.2f,\"t\":%.1f,\"st\":%u,\"ts\":%llu%s%s%s",
                                  (double)snap.weight_g,
                                  calibrated_c,
                                  (unsigned)snap.stable,
                                  (unsigned long long)snap.timestamp_ms,
                                  snap.hx711_ok ? "" : ",\"hx\":0",
                                  snap.overload ? ",\"ovl\":1" : "",
                                  snap.saturated ? ",\"sat\":1" : "");
        } else {
            prefix_len = snprintf(tx, sizeof(tx),
                                  "{\"w\":%.2f,\"t\":null,\"st\":%u,\"ts\":%llu%s%s%s",
                                  (double)snap.weight_g,
                                  (unsigned)snap.stable,
                                  (unsigned long long)snap.timestamp_ms,
                                  snap.hx711_ok ? "" : ",\"hx\":0",
                                  snap.overload ? ",\"ovl\":1" : "",
                                  snap.saturated ? ",\"sat\":1" : "");
        }

        size_t total = finalize_signed_frame(tx, sizeof(tx), prefix_len);
        send_frame_bytes(tx, total, false);

        uint64_t now_ms = (uint64_t)(esp_timer_get_time() / 1000LL);
        service_ai_led_patterns(now_ms);
        uint32_t rate_hz = atomic_load_explicit(&s_stream_rate_hz, memory_order_acquire);
        uint32_t period_ms = (rate_hz == 5U) ? 200U : (rate_hz == 10U) ? 100U : TELEMETRY_PERIOD_MS;
        TickType_t period_ticks = pdMS_TO_TICKS(period_ms);
        TickType_t now_ticks = xTaskGetTickCount();
        if ((now_ticks - last_wake) > period_ticks) {
            last_wake = now_ticks; // Prevent catch-up burst flooding after BT stalls
        }
        vTaskDelayUntil(&last_wake, period_ticks);
    }
}

esp_err_t bt_transport_start(void) {
    BaseType_t ok = xTaskCreatePinnedToCore(
        telemetry_tx_task,
        "bt_tx_c0",
        5120, // Extra headroom for 512-byte CAL_STATUS/SYS_INFO JSON frames
        NULL,
        tskIDLE_PRIORITY + 4,
        NULL,
        0 // PRO_CPU (Core 0)
    );
    return (ok == pdPASS) ? ESP_OK : ESP_ERR_NO_MEM;
}
