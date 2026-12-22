#include "bsp_ds18b20_rmt.h"
#include <stdbool.h>
#include <stdint.h>
#include "board_pins.h"
#include "driver/gpio.h"
#include "driver/rmt_rx.h"
#include "driver/rmt_tx.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "metrology_shared.h"

static const char *TAG = "bsp_ds18b20_rmt";

#define RMT_RES_HZ          1000000 // 1 us per tick
#define DS18B20_POLL_MS     2000
#define DS18B20_CONV_MS     780 // Margin above 750 ms max for clone DS18B20 12-bit conversion
#define CMD_SKIP_ROM        0xCC
#define CMD_CONVERT_T       0x44
#define CMD_READ_SCRATCHPAD 0xBE

static rmt_channel_handle_t s_tx_chan = NULL;
static rmt_channel_handle_t s_rx_chan = NULL;
static rmt_encoder_handle_t s_copy_encoder = NULL;
static QueueHandle_t s_rx_queue = NULL;
// Static RMT RX buffer owned exclusively by ds18b20_task (prevents stack UAF on timeout)
static rmt_symbol_word_t s_rmt_rx_buf[16];

static bool IRAM_ATTR rmt_rx_done_cb(rmt_channel_handle_t chan, const rmt_rx_done_event_data_t *edata, void *user_ctx) {
    (void)chan;
    (void)user_ctx;
    BaseType_t woken = pdFALSE;
    xQueueSendFromISR(s_rx_queue, edata, &woken);
    return woken == pdTRUE;
}

static void rmt_rx_recover(void) {
    if (s_rx_chan != NULL) {
        rmt_disable(s_rx_chan);
        rmt_enable(s_rx_chan);
    }
    xQueueReset(s_rx_queue);
}

static uint8_t onewire_crc8(const uint8_t *data, size_t len) {
    uint8_t crc = 0;
    for (size_t i = 0; i < len; i++) {
        uint8_t inbyte = data[i];
        for (int b = 0; b < 8; b++) {
            uint8_t mix = (crc ^ inbyte) & 0x01;
            crc >>= 1;
            if (mix) crc ^= 0x8C;
            inbyte >>= 1;
        }
    }
    return crc;
}

static bool onewire_reset_pulse(void) {
    rmt_receive_config_t rx_cfg = {
        .signal_range_min_ns = 1500,
        .signal_range_max_ns = 1000000,
    };
    xQueueReset(s_rx_queue);
    esp_err_t rx_err = rmt_receive(s_rx_chan, s_rmt_rx_buf, sizeof(s_rmt_rx_buf), &rx_cfg);
    if (rx_err == ESP_ERR_INVALID_STATE) {
        rmt_rx_recover();
        rx_err = rmt_receive(s_rx_chan, s_rmt_rx_buf, sizeof(s_rmt_rx_buf), &rx_cfg);
    }
    if (rx_err != ESP_OK) {
        return false;
    }

    rmt_symbol_word_t reset_sym = {
        .level0 = 0, .duration0 = 480,
        .level1 = 1, .duration1 = 480,
    };
    rmt_transmit_config_t tx_cfg = {.loop_count = 0, .flags.eot_level = 1};
    if (rmt_transmit(s_tx_chan, s_copy_encoder, &reset_sym, sizeof(reset_sym), &tx_cfg) != ESP_OK) {
        rmt_rx_recover();
        return false;
    }
    rmt_tx_wait_all_done(s_tx_chan, pdMS_TO_TICKS(50));

    rmt_rx_done_event_data_t evt;
    if (xQueueReceive(s_rx_queue, &evt, pdMS_TO_TICKS(50)) != pdTRUE) {
        rmt_rx_recover();
        return false;
    }
    // Presence pulse pulls line low for 60..240 us after release
    for (size_t i = 0; i < evt.num_symbols; i++) {
        if (evt.received_symbols[i].level1 == 0 &&
            evt.received_symbols[i].duration1 >= 45 &&
            evt.received_symbols[i].duration1 <= 300) {
            return true;
        }
        if (evt.received_symbols[i].level0 == 0 &&
            evt.received_symbols[i].duration0 >= 45 &&
            evt.received_symbols[i].duration0 <= 300) {
            return true;
        }
    }
    return false;
}

static void onewire_write_byte(uint8_t byte) {
    rmt_symbol_word_t syms[8];
    for (int bit = 0; bit < 8; bit++) {
        if ((byte >> bit) & 0x01) {
            syms[bit] = (rmt_symbol_word_t){.level0 = 0, .duration0 = 6, .level1 = 1, .duration1 = 64};
        } else {
            syms[bit] = (rmt_symbol_word_t){.level0 = 0, .duration0 = 60, .level1 = 1, .duration1 = 10};
        }
    }
    rmt_transmit_config_t tx_cfg = {.loop_count = 0, .flags.eot_level = 1};
    rmt_transmit(s_tx_chan, s_copy_encoder, syms, sizeof(syms), &tx_cfg);
    rmt_tx_wait_all_done(s_tx_chan, pdMS_TO_TICKS(50));
}

static uint8_t onewire_read_byte(void) {
    uint8_t out = 0;
    rmt_receive_config_t rx_cfg = {
        .signal_range_min_ns = 1000,
        .signal_range_max_ns = 200000,
    };
    rmt_symbol_word_t read_slot = {.level0 = 0, .duration0 = 4, .level1 = 1, .duration1 = 66};
    rmt_transmit_config_t tx_cfg = {.loop_count = 0, .flags.eot_level = 1};

    for (int bit = 0; bit < 8; bit++) {
        xQueueReset(s_rx_queue);
        if (rmt_receive(s_rx_chan, s_rmt_rx_buf, sizeof(s_rmt_rx_buf), &rx_cfg) != ESP_OK) {
            rmt_rx_recover();
            continue;
        }
        rmt_transmit(s_tx_chan, s_copy_encoder, &read_slot, sizeof(read_slot), &tx_cfg);
        rmt_tx_wait_all_done(s_tx_chan, pdMS_TO_TICKS(20));

        rmt_rx_done_event_data_t evt;
        if (xQueueReceive(s_rx_queue, &evt, pdMS_TO_TICKS(20)) == pdTRUE && evt.num_symbols > 0) {
            // If low pulse stayed <= 15 us, slave released line (bit = 1)
            if (evt.received_symbols[0].level0 == 0 && evt.received_symbols[0].duration0 <= 15) {
                out |= (1U << bit);
            }
        } else {
            rmt_rx_recover();
        }
    }
    return out;
}

static esp_err_t init_rmt_onewire(void) {
    s_rx_queue = xQueueCreate(4, sizeof(rmt_rx_done_event_data_t));
    if (!s_rx_queue) {
        return ESP_ERR_NO_MEM;
    }

    rmt_tx_channel_config_t tx_cfg = {
        .gpio_num = PIN_DS18B20_DQ,
        .clk_src = RMT_CLK_SRC_DEFAULT,
        .resolution_hz = RMT_RES_HZ,
        .mem_block_symbols = 64,
        .trans_queue_depth = 4,
        .flags.io_loop_back = true,
        .flags.io_od_mode = true,
    };
    esp_err_t err = rmt_new_tx_channel(&tx_cfg, &s_tx_chan);
    if (err != ESP_OK) return err;

    rmt_rx_channel_config_t rx_cfg = {
        .gpio_num = PIN_DS18B20_DQ,
        .clk_src = RMT_CLK_SRC_DEFAULT,
        .resolution_hz = RMT_RES_HZ,
        .mem_block_symbols = 64,
    };
    err = rmt_new_rx_channel(&rx_cfg, &s_rx_chan);
    if (err != ESP_OK) return err;

    rmt_rx_event_callbacks_t cbs = {.on_recv_done = rmt_rx_done_cb};
    err = rmt_rx_register_event_callbacks(s_rx_chan, &cbs, NULL);
    if (err != ESP_OK) return err;

    rmt_copy_encoder_config_t enc_cfg = {};
    err = rmt_new_copy_encoder(&enc_cfg, &s_copy_encoder);
    if (err != ESP_OK) return err;

    err = rmt_enable(s_tx_chan);
    if (err != ESP_OK) return err;
    err = rmt_enable(s_rx_chan);
    return err;
}

static void ds18b20_task(void *arg) {
    (void)arg;
    if (init_rmt_onewire() != ESP_OK) {
        ESP_LOGE(TAG, "Failed to initialize RMT 1-Wire on GPIO %d", PIN_DS18B20_DQ);
        vTaskDelete(NULL);
        return;
    }

    ESP_LOGI(TAG, "Core 0 DS18B20 RMT task active on GPIO %d", PIN_DS18B20_DQ);

    bool temp_lpf_init = false;
    float temp_lpf_millic = 25000.0f;

    while (1) {
        if (!onewire_reset_pulse()) {
            temp_lpf_init = false;
            atomic_store_explicit(&g_metrology_shared.temp_available, false, memory_order_release);
            if (!atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) { gpio_set_level(PIN_LED_TEMP_PROBE, 0); }
            vTaskDelay(pdMS_TO_TICKS(DS18B20_POLL_MS));
            continue;
        }

        onewire_write_byte(CMD_SKIP_ROM);
        onewire_write_byte(CMD_CONVERT_T);
        vTaskDelay(pdMS_TO_TICKS(DS18B20_CONV_MS)); // 12-bit DS18B20 conversion window without blocking Core 1

        if (!onewire_reset_pulse()) {
            temp_lpf_init = false;
            atomic_store_explicit(&g_metrology_shared.temp_available, false, memory_order_release);
            if (!atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) { gpio_set_level(PIN_LED_TEMP_PROBE, 0); }
            vTaskDelay(pdMS_TO_TICKS(DS18B20_POLL_MS - DS18B20_CONV_MS));
            continue;
        }

        onewire_write_byte(CMD_SKIP_ROM);
        onewire_write_byte(CMD_READ_SCRATCHPAD);

        uint8_t scratchpad[9];
        for (int i = 0; i < 9; i++) {
            scratchpad[i] = onewire_read_byte();
        }

        bool all_zero = true;
        bool all_ff = true;
        for (int i = 0; i < 9; i++) {
            if (scratchpad[i] != 0x00) all_zero = false;
            if (scratchpad[i] != 0xFF) all_ff = false;
        }

        if (!all_zero && !all_ff && onewire_crc8(scratchpad, 8) == scratchpad[8]) {
            int16_t raw_temp = (int16_t)((scratchpad[1] << 8) | scratchpad[0]);
            // Guard DS18B20 power-on-reset sentinel (85.0 C / 0x0550) before first real conversion
            if (!temp_lpf_init && raw_temp == 0x0550) {
                vTaskDelay(pdMS_TO_TICKS(DS18B20_POLL_MS - DS18B20_CONV_MS));
                continue;
            }
            int32_t millic = (int32_t)raw_temp * 625 / 10; // 0.0625 C/LSB -> milli-C
            if (millic >= -55000 && millic <= 125000) {
                if (!temp_lpf_init) {
                    temp_lpf_millic = (float)millic;
                    temp_lpf_init = true;
                } else {
                    // Smooth +/-0.0625 C quantization steps so thermal drift compensation stays quiet
                    temp_lpf_millic = (0.25f * (float)millic) + (0.75f * temp_lpf_millic);
                }
                atomic_store_explicit(&g_metrology_shared.temp_millic, (int32_t)temp_lpf_millic, memory_order_release);
                atomic_store_explicit(&g_metrology_shared.temp_available, true, memory_order_release);
                if (!atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) { gpio_set_level(PIN_LED_TEMP_PROBE, 1); }
            } else {
                temp_lpf_init = false;
                atomic_store_explicit(&g_metrology_shared.temp_available, false, memory_order_release);
                if (!atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) { gpio_set_level(PIN_LED_TEMP_PROBE, 0); }
            }
        } else {
            temp_lpf_init = false;
            atomic_store_explicit(&g_metrology_shared.temp_available, false, memory_order_release);
            if (!atomic_load_explicit(&g_metrology_shared.led_temp_override, memory_order_acquire)) { gpio_set_level(PIN_LED_TEMP_PROBE, 0); }
        }

        vTaskDelay(pdMS_TO_TICKS(DS18B20_POLL_MS - DS18B20_CONV_MS));
    }
}

esp_err_t bsp_ds18b20_rmt_start(void) {
    BaseType_t ok = xTaskCreatePinnedToCore(
        ds18b20_task,
        "ds18b20_c0",
        4096,
        NULL,
        tskIDLE_PRIORITY + 3,
        NULL,
        0 // PRO_CPU (Core 0)
    );
    return (ok == pdPASS) ? ESP_OK : ESP_ERR_NO_MEM;
}
