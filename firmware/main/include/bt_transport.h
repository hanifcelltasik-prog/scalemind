#pragma once

#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Start Core 0 (PRO_CPU) Bluetooth Classic SPP + BLE GATT transport,
 * 20 Hz XOR-signed telemetry serializer, command parser, and TWDT feeder.
 */
esp_err_t bt_transport_start(void);

#ifdef __cplusplus
}
#endif
