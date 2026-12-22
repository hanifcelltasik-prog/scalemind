#include "bsp_button.h"
#include <stdbool.h>
#include <stdint.h>
#include "board_pins.h"
#include "driver/gpio.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "metrology_shared.h"

static const char *TAG = "bsp_button";

#define BTN_POLL_MS          20
#define BTN_DEBOUNCE_TICKS   2      // 40 ms stable debounce
#define BTN_SHORT_MAX_MS     600    // <= 600 ms counts as short press
#define BTN_DOUBLE_WIN_MS    350    // Wait up to 350 ms for second tap
#define BTN_LONG_MIN_MS      1500   // 1.5 s triggers LONG event
#define BTN_LONG_MAX_MS      4000   // Guard window upper documentation bound
#define BTN_STUCK_GUARD_MS   10000  // Ignore held button after 10 s until released

static void post_button_event(btn_event_t evt, uint64_t now_ms) {
    if (evt == BTN_EVT_DOUBLE) {
        // Trigger local TARE immediately on Core 1 (works even when BT is disconnected)
        if (!atomic_load_explicit(&g_metrology_shared.cal_burst_active, memory_order_acquire)) {
            atomic_store_explicit(&g_metrology_shared.last_cmd_done, false, memory_order_release);
            atomic_store_explicit(&g_metrology_shared.cmd_tare, true, memory_order_release);
        }
    }

    atomic_store_explicit(&g_metrology_shared.pending_btn_event, (uint8_t)evt, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.btn_led_start_ms, (uint32_t)now_ms, memory_order_release);
    atomic_store_explicit(&g_metrology_shared.btn_led_pattern, (uint8_t)evt, memory_order_release);

    const char *label = (evt == BTN_EVT_SHORT) ? "SHORT(PTT)" :
                        (evt == BTN_EVT_DOUBLE) ? "DOUBLE(TARE)" :
                        (evt == BTN_EVT_LONG) ? "LONG" : "NONE";
    ESP_LOGI(TAG, "GPIO %d gesture: %s", PIN_BTN_INTERACT, label);
}

static void button_task(void *arg) {
    (void)arg;

    // External pull-up resistor to VCC is installed on hardware; disable internal pulls
    gpio_config_t btn_cfg = {
        .pin_bit_mask = (1ULL << PIN_BTN_INTERACT),
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_DISABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    esp_err_t err = gpio_config(&btn_cfg);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "Failed to configure GPIO %d: %s", PIN_BTN_INTERACT, esp_err_to_name(err));
        vTaskDelete(NULL);
        return;
    }

    ESP_LOGI(TAG, "Core 0 button task active on GPIO %d (Active-LOW, ext pull-up)", PIN_BTN_INTERACT);

    bool stable_pressed = false;
    bool last_raw_pressed = false;
    int debounce_cnt = 0;

    uint64_t press_start_ms = 0;
    bool long_fired = false;
    bool stuck_ignored = false;

    bool single_pending = false;
    uint64_t last_release_ms = 0;

    while (1) {
        uint64_t now_ms = (uint64_t)(esp_timer_get_time() / 1000LL);
        bool raw_pressed = (gpio_get_level(PIN_BTN_INTERACT) == 0);

        if (raw_pressed != last_raw_pressed) {
            last_raw_pressed = raw_pressed;
            debounce_cnt = 0;
        } else if (debounce_cnt < BTN_DEBOUNCE_TICKS) {
            debounce_cnt++;
            if (debounce_cnt == BTN_DEBOUNCE_TICKS && raw_pressed != stable_pressed) {
                stable_pressed = raw_pressed;
                if (stable_pressed) {
                    press_start_ms = now_ms;
                    long_fired = false;
                    stuck_ignored = false;
                } else {
                    // Released
                    uint64_t held_ms = now_ms - press_start_ms;
                    if (!long_fired && !stuck_ignored && held_ms <= BTN_SHORT_MAX_MS) {
                        if (single_pending && (now_ms - last_release_ms) <= BTN_DOUBLE_WIN_MS) {
                            // Double press confirmed -> TARE
                            single_pending = false;
                            post_button_event(BTN_EVT_DOUBLE, now_ms);
                        } else {
                            single_pending = true;
                            last_release_ms = now_ms;
                        }
                    } else if (!long_fired && !stuck_ignored &&
                               held_ms >= BTN_LONG_MIN_MS && held_ms <= BTN_LONG_MAX_MS) {
                        single_pending = false;
                        post_button_event(BTN_EVT_LONG, now_ms);
                    }
                    long_fired = false;
                    stuck_ignored = false;
                }
            }
        }

        // Fire LONG while still held at 1.5s for responsive tactile feel
        if (stable_pressed && !long_fired && !stuck_ignored) {
            uint64_t held_ms = now_ms - press_start_ms;
            if (held_ms >= BTN_STUCK_GUARD_MS) {
                stuck_ignored = true;
                single_pending = false;
                ESP_LOGW(TAG, "GPIO %d held > %d ms (stuck guard active)", PIN_BTN_INTERACT, BTN_STUCK_GUARD_MS);
            } else if (held_ms >= BTN_LONG_MIN_MS) {
                long_fired = true;
                single_pending = false;
                post_button_event(BTN_EVT_LONG, now_ms);
            }
        }

        // Flush pending single short press after double-click window expires
        if (single_pending && !stable_pressed && (now_ms - last_release_ms) > BTN_DOUBLE_WIN_MS) {
            single_pending = false;
            post_button_event(BTN_EVT_SHORT, now_ms);
        }

        vTaskDelay(pdMS_TO_TICKS(BTN_POLL_MS));
    }
}

esp_err_t bsp_button_start(void) {
    BaseType_t ok = xTaskCreatePinnedToCore(
        button_task,
        "button_c0",
        2560,
        NULL,
        tskIDLE_PRIORITY + 3,
        NULL,
        0 // PRO_CPU (Core 0)
    );
    return (ok == pdPASS) ? ESP_OK : ESP_ERR_NO_MEM;
}
