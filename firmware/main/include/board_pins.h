#pragma once

#include "driver/gpio.h"

// Mandatory SmartScale GPIO Pinout (ARCHITECTURE.md 2.1)
#define PIN_HX711_DOUT      GPIO_NUM_26
#define PIN_HX711_SCK       GPIO_NUM_25
#define PIN_DS18B20_DQ      GPIO_NUM_16
#define PIN_LED_BT_STATUS   GPIO_NUM_2
#define PIN_LED_TEMP_PROBE  GPIO_NUM_15
// Physical interaction button (Active-LOW to GND, external pull-up to VCC installed)
#define PIN_BTN_INTERACT    GPIO_NUM_27
