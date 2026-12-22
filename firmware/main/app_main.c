#include "board_pins.h"
#include "bsp_button.h"
#include "bsp_ds18b20_rmt.h"
#include "bt_transport.h"
#include "driver/gpio.h"
#include "esp_err.h"
#include "esp_log.h"
#include "esp_task_wdt.h"
#include "metrology_engine.h"
#include "metrology_shared.h"
#include "nvs_storage.h"

static const char *TAG = "app_main";

metrology_shared_t g_metrology_shared;

static void init_status_leds(void) {
    gpio_config_t led_cfg = {
        .pin_bit_mask = (1ULL << PIN_LED_BT_STATUS) | (1ULL << PIN_LED_TEMP_PROBE),
        .mode = GPIO_MODE_OUTPUT,
        .pull_up_en = GPIO_PULLUP_DISABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    ESP_ERROR_CHECK(gpio_config(&led_cfg));
    gpio_set_level(PIN_LED_BT_STATUS, 0);
    gpio_set_level(PIN_LED_TEMP_PROBE, 0);
}

static void configure_twdt_750ms(void) {
    esp_task_wdt_config_t twdt_cfg = {
        .timeout_ms = 750,
        .idle_core_mask = (1U << 0), // Monitor PRO_CPU idle; Core 1 handles deterministic ISR/DSP
        .trigger_panic = true,
    };
    esp_err_t err = esp_task_wdt_reconfigure(&twdt_cfg);
    if (err == ESP_ERR_INVALID_STATE) {
        ESP_ERROR_CHECK(esp_task_wdt_init(&twdt_cfg));
    } else {
        ESP_ERROR_CHECK(err);
    }
}

void app_main(void) {
    ESP_LOGI(TAG, "Scale-SamHL32D ESP32 Dual-Core AMP Firmware v1.3.0 booting...");

    ESP_ERROR_CHECK(nvs_storage_init());
    configure_twdt_750ms();
    metrology_shared_init();
    init_status_leds();

    // Core 1 (APP_CPU): Deterministic 80 SPS HX711 ISR + DSP
    ESP_ERROR_CHECK(metrology_engine_start());

    // Core 0 (PRO_CPU): RMT DS18B20 2000ms poll, GPIO 27 button & Bluetooth 20 Hz transport
    ESP_ERROR_CHECK(bsp_ds18b20_rmt_start());
    ESP_ERROR_CHECK(bsp_button_start());
    ESP_ERROR_CHECK(bt_transport_start());
}
