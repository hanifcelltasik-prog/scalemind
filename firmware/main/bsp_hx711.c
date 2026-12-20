#include "bsp_hx711.h"
#include <stdatomic.h>
#include "board_pins.h"
#include "driver/gpio.h"
#include "esp_attr.h"
#include "esp_rom_sys.h"
#include "freertos/portmacro.h"

static portMUX_TYPE s_hx711_spinlock = portMUX_INITIALIZER_UNLOCKED;
static TaskHandle_t s_consumer_task = NULL;
static atomic_bool s_reading_in_progress = false;

static void IRAM_ATTR hx711_dout_isr_handler(void *arg) {
    (void)arg;
    if (atomic_load_explicit(&s_reading_in_progress, memory_order_relaxed)) {
        return;
    }
    BaseType_t higher_woken = pdFALSE;
    if (s_consumer_task != NULL) {
        vTaskNotifyGiveFromISR(s_consumer_task, &higher_woken);
        if (higher_woken == pdTRUE) {
            portYIELD_FROM_ISR();
        }
    }
}

esp_err_t bsp_hx711_init(TaskHandle_t consumer_task) {
    s_consumer_task = consumer_task;
    atomic_store_explicit(&s_reading_in_progress, false, memory_order_release);

    gpio_config_t sck_cfg = {
        .pin_bit_mask = (1ULL << PIN_HX711_SCK),
        .mode = GPIO_MODE_OUTPUT,
        .pull_up_en = GPIO_PULLUP_DISABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    esp_err_t err = gpio_config(&sck_cfg);
    if (err != ESP_OK) {
        return err;
    }
    gpio_set_level(PIN_HX711_SCK, 0);

    // Weak internal pull-up keeps floating/unplugged DOUT safely HIGH instead of picking up 0s/noise
    gpio_config_t dout_cfg = {
        .pin_bit_mask = (1ULL << PIN_HX711_DOUT),
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_NEGEDGE,
    };
    err = gpio_config(&dout_cfg);
    if (err != ESP_OK) {
        return err;
    }

    err = gpio_install_isr_service(ESP_INTR_FLAG_IRAM);
    if (err != ESP_OK && err != ESP_ERR_INVALID_STATE) {
        return err;
    }

    return gpio_isr_handler_add(PIN_HX711_DOUT, hx711_dout_isr_handler, NULL);
}

void bsp_hx711_reset_pulse(void) {
    atomic_store_explicit(&s_reading_in_progress, true, memory_order_release);
    gpio_intr_disable(PIN_HX711_DOUT);
    gpio_set_level(PIN_HX711_SCK, 1);
    esp_rom_delay_us(80); // >60 us powers down and resets HX711 internal state
    gpio_set_level(PIN_HX711_SCK, 0);
    esp_rom_delay_us(10);
    atomic_store_explicit(&s_reading_in_progress, false, memory_order_release);
    gpio_intr_enable(PIN_HX711_DOUT);
}

bool bsp_hx711_read_raw(int32_t *out_raw, bool *out_saturated) {
    if (out_saturated != NULL) {
        *out_saturated = false;
    }
    if (out_raw == NULL || gpio_get_level(PIN_HX711_DOUT) != 0) {
        return false;
    }

    // Mask GPIO26 falling-edge ISR so 24-bit data shifts never trigger false sample notifications
    atomic_store_explicit(&s_reading_in_progress, true, memory_order_release);
    gpio_intr_disable(PIN_HX711_DOUT);

    uint32_t raw = 0;

    // Lock per individual clock pulse (~2-3 us each, strictly < 15 us) to keep HX711 out of
    // >60 us power-down without starving Core 1 interrupts across all 25 pulses.
    for (int i = 0; i < 24; i++) {
        portENTER_CRITICAL(&s_hx711_spinlock);
        gpio_set_level(PIN_HX711_SCK, 1);
        esp_rom_delay_us(1);
        uint32_t bit = (uint32_t)(gpio_get_level(PIN_HX711_DOUT) & 0x1);
        gpio_set_level(PIN_HX711_SCK, 0);
        portEXIT_CRITICAL(&s_hx711_spinlock);
        raw = (raw << 1) | bit;
        esp_rom_delay_us(1);
    }
    // 25th pulse selects Channel A, Gain 128 and forces HX711 DOUT back HIGH
    portENTER_CRITICAL(&s_hx711_spinlock);
    gpio_set_level(PIN_HX711_SCK, 1);
    esp_rom_delay_us(1);
    gpio_set_level(PIN_HX711_SCK, 0);
    portEXIT_CRITICAL(&s_hx711_spinlock);
    esp_rom_delay_us(2);
    int post_pulse_dout = gpio_get_level(PIN_HX711_DOUT);

    atomic_store_explicit(&s_reading_in_progress, false, memory_order_release);
    gpio_intr_enable(PIN_HX711_DOUT);

    // If DOUT stayed LOW after 25th pulse with all-zero/all-one word, line is shorted/disconnected
    if (post_pulse_dout == 0 && (raw == 0x000000U || raw == 0xFFFFFFU)) {
        return false;
    }

    // Detect 24-bit full-scale rail saturation (overload or open bridge)
    if (out_saturated != NULL && (raw == 0x7FFFFFU || raw == 0x800000U)) {
        *out_saturated = true;
    }

    // Sign-extend 24-bit two's complement to int32_t
    if (raw & 0x00800000U) {
        raw |= 0xFF000000U;
    }
    *out_raw = (int32_t)raw;
    return true;
}
