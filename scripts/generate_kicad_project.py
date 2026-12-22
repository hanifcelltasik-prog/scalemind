#!/usr/bin/env python3
"""
Native KiCad 9.0 Project & Schematic Generator for ScaleMind AI (Scale-SamHL32D).

Generates a 100% self-contained KiCad 9.0.6 project (embedded lib_symbols, zero
missing-library warnings) directly verified against firmware/main/include/board_pins.h:
  - docs/hardware/kicad/ScaleMindAI.kicad_pro
  - docs/hardware/kicad/ScaleMindAI.kicad_sch

Every pin, wire vertex, junction, label, and power symbol is snapped to an exact
2.54 mm (100 mil) grid for 0-error KiCad 9.0 ERC compliance.
"""

from __future__ import annotations

import json
import re
import uuid
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
BOARD_PINS_H = ROOT_DIR / "firmware" / "main" / "include" / "board_pins.h"
KICAD_DIR = ROOT_DIR / "docs" / "hardware" / "kicad"
PROJ_NAME = "ScaleMindAI"

GRID = 2.54


def g(n: int) -> float:
    """Convert integer grid steps (100 mil) to mm rounded cleanly."""
    return round(n * GRID, 4)


def uid(seed: str) -> str:
    """Deterministic UUIDv5 so regenerating produces clean, diff-friendly KiCad files."""
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"scalemind-kicad-v1:{seed}"))


def verify_board_pins_h() -> dict[str, int]:
    text = BOARD_PINS_H.read_text(encoding="utf-8")
    parsed = {m: int(n) for m, n in re.findall(r"#define\s+(PIN_\w+)\s+GPIO_NUM_(\d+)", text)}
    expected = {
        "PIN_HX711_DOUT": 26,
        "PIN_HX711_SCK": 25,
        "PIN_DS18B20_DQ": 16,
        "PIN_LED_BT_STATUS": 2,
        "PIN_LED_TEMP_PROBE": 15,
        "PIN_BTN_INTERACT": 27,
    }
    for k, v in expected.items():
        if parsed.get(k) != v:
            raise ValueError(f"Pin mismatch for {k}: got {parsed.get(k)}, expected {v}")
    return parsed


# ---------------------------------------------------------------------------
# KiCad 9.0 S-expression Builders
# ---------------------------------------------------------------------------
def _prop(name: str, val: str, x: float, y: float, size: float = 1.27, hide: bool = False,
          justify: str = "") -> str:
    hide_s = " (hide yes)" if hide else ""
    just_s = f" (justify {justify})" if justify else ""
    return (
        f'    (property "{name}" "{val}" (at {x:.2f} {y:.2f} 0)\n'
        f'      (effects (font (size {size:.2f} {size:.2f})){just_s}{hide_s})\n'
        f'    )'
    )


def _pin(ptype: str, num: str, name: str, x: float, y: float, angle: int, length: float = 5.08) -> str:
    return (
        f'        (pin {ptype} line (at {x:.2f} {y:.2f} {angle}) (length {length:.2f})\n'
        f'          (name "{name}" (effects (font (size 1.27 1.27))))\n'
        f'          (number "{num}" (effects (font (size 1.016 1.016))))\n'
        f'        )'
    )


def build_lib_symbols() -> str:
    """Self-contained KiCad 9.0 lib_symbols matching exact ScaleMind AI hardware."""
    return """  (lib_symbols
    (symbol "ScaleMind:ESP32_DevKit_V1"
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "U" (at 0 27.94 0) (effects (font (size 1.27 1.27) bold)))
      (property "Value" "ESP32_DevKit_V1" (at 0 -27.94 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Module:ESP32-WROOM-32" (at 0 -30.48 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Description" "ESP32 DevKit V1 (30-Pin, ESP-WROOM-32, 4MB Flash)" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "ESP32_DevKit_V1_0_1"
        (rectangle (start -20.32 25.40) (end 20.32 -25.40)
          (stroke (width 0.3048) (type default))
          (fill (type background))
        )
        (text "ESP-WROOM-32" (at 0 20.32 0) (effects (font (size 1.524 1.524) bold)))
        (text "Dual-Core AMP" (at 0 16.51 0) (effects (font (size 1.143 1.143))))
        (text "Core 0: BT/RMT/BTN" (at 0 -17.78 0) (effects (font (size 1.016 1.016))))
        (text "Core 1: HX711 DSP" (at 0 -21.59 0) (effects (font (size 1.016 1.016))))
      )
      (symbol "ESP32_DevKit_V1_1_1"
""" + "\n".join([
        _pin("power_in", "1", "3V3", -25.40, 12.70, 0),
        _pin("bidirectional", "2", "GPIO26_D26", -25.40, 5.08, 0),
        _pin("bidirectional", "3", "GPIO25_D25", -25.40, 0.00, 0),
        _pin("power_in", "4", "VIN_5V", -25.40, -10.16, 0),
        _pin("power_in", "5", "GND", -25.40, -15.24, 0),
        _pin("bidirectional", "6", "GPIO16_RX2", 25.40, 12.70, 180),
        _pin("bidirectional", "7", "GPIO27_D27", 25.40, 5.08, 180),
        _pin("bidirectional", "8", "GPIO2_D2", 25.40, -5.08, 180),
        _pin("bidirectional", "9", "GPIO15_D15", 25.40, -12.70, 180),
    ]) + """
      )
    )
    (symbol "ScaleMind:HX711_Module_Green"
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "U" (at 0 20.32 0) (effects (font (size 1.27 1.27) bold)))
      (property "Value" "HX711_Green_PCB" (at 0 -20.32 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Package_SO:SOP-16_3.9x9.9mm_P1.27mm" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Description" "HX711 Weight Sensor Module Green PCB (Indonesian Market, Mod Pin 15 RATE->VCC for 80 SPS)" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "HX711_Module_Green_0_1"
        (rectangle (start -15.24 17.78) (end 15.24 -17.78)
          (stroke (width 0.3048) (type default))
          (fill (type background))
        )
        (text "HX711" (at 0 2.54 0) (effects (font (size 1.524 1.524) bold)))
        (text "24-Bit ADC" (at 0 -1.27 0) (effects (font (size 1.016 1.016))))
        (text "MOD: 80 SPS*" (at 0 -5.08 0) (effects (font (size 1.016 1.016))))
      )
      (symbol "HX711_Module_Green_1_1"
""" + "\n".join([
        _pin("passive", "1", "E+", -20.32, 12.70, 0),
        _pin("passive", "2", "E-", -20.32, 7.62, 0),
        _pin("passive", "3", "A-", -20.32, 2.54, 0),
        _pin("passive", "4", "A+", -20.32, -2.54, 0),
        _pin("passive", "5", "B-", -20.32, -7.62, 0),
        _pin("passive", "6", "B+", -20.32, -12.70, 0),
        _pin("power_in", "7", "VCC", 20.32, 10.16, 180),
        _pin("output", "8", "DT", 20.32, 2.54, 180),
        _pin("input", "9", "SCK", 20.32, -2.54, 180),
        _pin("power_in", "10", "GND", 20.32, -10.16, 180),
    ]) + """
      )
    )
    (symbol "ScaleMind:LoadCell_4Wire"
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "J" (at 0 15.24 0) (effects (font (size 1.27 1.27) bold)))
      (property "Value" "TAL220_YZC131" (at 0 -15.24 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Connector_PinHeader_2.54mm:PinHeader_1x04_P2.54mm_Vertical" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Description" "4-Wire Wheatstone Bridge Load Cell (Red=E+, Blk=E-, Wht=A-, Grn=A+)" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "LoadCell_4Wire_0_1"
        (rectangle (start -12.70 12.70) (end 12.70 -12.70)
          (stroke (width 0.254) (type default))
          (fill (type background))
        )
        (polyline (pts (xy -2.54 5.08) (xy 2.54 0) (xy -2.54 -5.08) (xy -7.62 0) (xy -2.54 5.08))
          (stroke (width 0.2032) (type default)) (fill (type none))
        )
        (text "5kg" (at -2.54 0 0) (effects (font (size 1.016 1.016) bold)))
      )
      (symbol "LoadCell_4Wire_1_1"
""" + "\n".join([
        _pin("passive", "1", "RED_E+", 17.78, 7.62, 180),
        _pin("passive", "2", "BLK_E-", 17.78, 2.54, 180),
        _pin("passive", "3", "WHT_A-", 17.78, -2.54, 180),
        _pin("passive", "4", "GRN_A+", 17.78, -7.62, 180),
    ]) + """
      )
    )
    (symbol "ScaleMind:DS18B20_Probe"
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "J" (at 0 10.16 0) (effects (font (size 1.27 1.27) bold)))
      (property "Value" "DS18B20" (at 0 -10.16 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Connector_PinHeader_2.54mm:PinHeader_1x03_P2.54mm_Vertical" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Description" "DS18B20 Waterproof 1-Wire Temperature Probe (Optional)" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "DS18B20_Probe_0_1"
        (rectangle (start -10.16 7.62) (end 10.16 -7.62)
          (stroke (width 0.254) (type default))
          (fill (type background))
        )
        (text "1-Wire" (at 2.54 0 0) (effects (font (size 1.016 1.016))))
      )
      (symbol "DS18B20_Probe_1_1"
""" + "\n".join([
        _pin("power_in", "1", "VDD_R", -15.24, 5.08, 0),
        _pin("bidirectional", "2", "DQ_Y", -15.24, 0.00, 0),
        _pin("power_in", "3", "GND_B", -15.24, -5.08, 0),
    ]) + """
      )
    )
    (symbol "Device:R"
      (pin_numbers (hide yes))
      (pin_names (offset 0))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "R" (at 2.54 0 0) (effects (font (size 1.27 1.27))))
      (property "Value" "R" (at 2.54 -2.54 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Resistor_THT:R_Axial_DIN0207_L6.3mm_D2.5mm_P10.16mm_Horizontal" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "R_0_1"
        (rectangle (start -1.016 -2.54) (end 1.016 2.54)
          (stroke (width 0.254) (type default))
          (fill (type none))
        )
      )
      (symbol "R_1_1"
        (pin passive line (at 0 5.08 270) (length 2.54) (name "~" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
        (pin passive line (at 0 -5.08 90) (length 2.54) (name "~" (effects (font (size 1.27 1.27)))) (number "2" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "Device:C"
      (pin_numbers (hide yes))
      (pin_names (offset 0))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "C" (at 2.54 1.27 0) (effects (font (size 1.27 1.27))))
      (property "Value" "C" (at 2.54 -1.27 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Capacitor_THT:C_Disc_D5.0mm_W2.5mm_P5.00mm" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "C_0_1"
        (polyline (pts (xy -2.032 0.762) (xy 2.032 0.762)) (stroke (width 0.508) (type default)) (fill (type none)))
        (polyline (pts (xy -2.032 -0.762) (xy 2.032 -0.762)) (stroke (width 0.508) (type default)) (fill (type none)))
      )
      (symbol "C_1_1"
        (pin passive line (at 0 5.08 270) (length 4.318) (name "~" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
        (pin passive line (at 0 -5.08 90) (length 4.318) (name "~" (effects (font (size 1.27 1.27)))) (number "2" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "Device:LED"
      (pin_numbers (hide yes))
      (pin_names (offset 0))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "D" (at 3.81 1.27 0) (effects (font (size 1.27 1.27))))
      (property "Value" "LED" (at 3.81 -1.27 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "LED_THT:LED_D5.0mm" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "LED_0_1"
        (polyline (pts (xy -1.27 1.27) (xy 1.27 1.27) (xy 0 -1.27) (xy -1.27 1.27)) (stroke (width 0.254) (type default)) (fill (type none)))
        (polyline (pts (xy -1.27 -1.27) (xy 1.27 -1.27)) (stroke (width 0.3556) (type default)) (fill (type none)))
        (polyline (pts (xy 1.778 0.508) (xy 3.302 -1.016)) (stroke (width 0.2032) (type default)) (fill (type none)))
        (polyline (pts (xy 1.778 -0.508) (xy 3.302 -2.032)) (stroke (width 0.2032) (type default)) (fill (type none)))
      )
      (symbol "LED_1_1"
        (pin passive line (at 0 5.08 270) (length 3.81) (name "A" (effects (font (size 1.27 1.27)))) (number "2" (effects (font (size 1.27 1.27)))))
        (pin passive line (at 0 -5.08 90) (length 3.81) (name "K" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "Switch:SW_Push"
      (pin_numbers (hide yes))
      (pin_names (offset 0))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "SW" (at 3.81 1.27 0) (effects (font (size 1.27 1.27))))
      (property "Value" "SW_Push" (at 3.81 -1.27 0) (effects (font (size 1.27 1.27))))
      (property "Footprint" "Button_Switch_THT:SW_PUSH_6mm" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (symbol "SW_Push_0_1"
        (circle (center 0 2.032) (radius 0.508) (stroke (width 0) (type default)) (fill (type none)))
        (circle (center 0 -2.032) (radius 0.508) (stroke (width 0) (type default)) (fill (type none)))
        (polyline (pts (xy 1.524 2.54) (xy 1.524 -2.54)) (stroke (width 0.254) (type default)) (fill (type none)))
        (polyline (pts (xy 1.524 0) (xy 2.54 0)) (stroke (width 0.254) (type default)) (fill (type none)))
      )
      (symbol "SW_Push_1_1"
        (pin passive line (at 0 5.08 270) (length 2.54) (name "1" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
        (pin passive line (at 0 -5.08 90) (length 2.54) (name "2" (effects (font (size 1.27 1.27)))) (number "2" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "power:+3V3"
      (power)
      (pin_numbers (hide yes))
      (pin_names (offset 0) (hide yes))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "#PWR" (at 0 -3.81 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Value" "+3V3" (at 0 3.556 0) (effects (font (size 1.27 1.27))))
      (symbol "+3V3_0_1"
        (polyline (pts (xy -0.762 1.27) (xy 0 2.54)) (stroke (width 0) (type default)) (fill (type none)))
        (polyline (pts (xy 0 2.54) (xy 0.762 1.27)) (stroke (width 0) (type default)) (fill (type none)))
        (polyline (pts (xy 0 0) (xy 0 2.54)) (stroke (width 0) (type default)) (fill (type none)))
      )
      (symbol "+3V3_1_1"
        (pin power_in line (at 0 0 90) (length 0) (name "~" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "power:GND"
      (power)
      (pin_numbers (hide yes))
      (pin_names (offset 0) (hide yes))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "#PWR" (at 0 -6.35 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Value" "GND" (at 0 -3.81 0) (effects (font (size 1.27 1.27))))
      (symbol "GND_0_1"
        (polyline (pts (xy 0 0) (xy 0 -1.27) (xy 1.27 -1.27) (xy 0 -2.54) (xy -1.27 -1.27) (xy 0 -1.27)) (stroke (width 0) (type default)) (fill (type none)))
      )
      (symbol "GND_1_1"
        (pin power_in line (at 0 0 270) (length 0) (name "~" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
      )
    )
    (symbol "power:PWR_FLAG"
      (power)
      (pin_numbers (hide yes))
      (pin_names (offset 0) (hide yes))
      (exclude_from_sim no)
      (in_bom yes)
      (on_board yes)
      (property "Reference" "#FLG" (at 0 1.905 0) (effects (font (size 1.27 1.27)) (hide yes)))
      (property "Value" "PWR_FLAG" (at 0 3.81 0) (effects (font (size 1.016 1.016))))
      (symbol "PWR_FLAG_0_1"
        (polyline (pts (xy 0 0) (xy 0 1.27) (xy -1.016 1.905) (xy 0 2.54) (xy 1.016 1.905) (xy 0 1.27)) (stroke (width 0) (type default)) (fill (type none)))
      )
      (symbol "PWR_FLAG_1_1"
        (pin power_out line (at 0 0 90) (length 0) (name "~" (effects (font (size 1.27 1.27)))) (number "1" (effects (font (size 1.27 1.27)))))
      )
    )
  )"""


def _sym_inst(lib_id: str, ref: str, val: str, x: float, y: float, rot: int = 0,
              ref_off: tuple[float, float] = (0, -28), val_off: tuple[float, float] = (0, 28),
              pin_nums: list[str] | None = None, hide_ref: bool = False, hide_val: bool = False) -> str:
    pins_s = ""
    if pin_nums:
        pins_s = "\n" + "\n".join(f'    (pin "{p}" (uuid "{uid(ref + ":pin:" + p)}"))' for p in pin_nums)
    suid = uid(f"sym:{ref}:{x}:{y}")
    return (
        f'  (symbol (lib_id "{lib_id}") (at {x:.2f} {y:.2f} {rot}) (unit 1)\n'
        f'    (exclude_from_sim no) (in_bom yes) (on_board yes) (dnp no)\n'
        f'    (uuid "{suid}")\n'
        + _prop("Reference", ref, x + ref_off[0], y + ref_off[1], hide=hide_ref) + "\n"
        + _prop("Value", val, x + val_off[0], y + val_off[1], hide=hide_val) + "\n"
        + _prop("Footprint", "", x, y, hide=True) + "\n"
        + _prop("Datasheet", "", x, y, hide=True)
        + pins_s + "\n"
        f'    (instances\n'
        f'      (project "{PROJ_NAME}"\n'
        f'        (path "/{uid("root")}" (reference "{ref}") (unit 1))\n'
        f'      )\n'
        f'    )\n'
        f'  )'
    )


def _wire_s(x1: float, y1: float, x2: float, y2: float, tag: str = "") -> str:
    return (
        f'  (wire (pts (xy {x1:.2f} {y1:.2f}) (xy {x2:.2f} {y2:.2f}))\n'
        f'    (stroke (width 0) (type default))\n'
        f'    (uuid "{uid(f"w:{x1}:{y1}:{x2}:{y2}:{tag}")}")\n'
        f'  )'
    )


def _junc_s(x: float, y: float) -> str:
    return f'  (junction (at {x:.2f} {y:.2f}) (diameter 0) (color 0 0 0 0) (uuid "{uid(f"j:{x}:{y}")}"))'


def _nc_s(x: float, y: float) -> str:
    return f'  (no_connect (at {x:.2f} {y:.2f}) (uuid "{uid(f"nc:{x}:{y}")}"))'


def _lbl_s(text: str, x: float, y: float, angle: int = 0) -> str:
    return (
        f'  (label "{text}" (at {x:.2f} {y:.2f} {angle})\n'
        f'    (effects (font (size 1.27 1.27) bold) (justify left bottom))\n'
        f'    (uuid "{uid(f"lbl:{text}:{x}:{y}")}")\n'
        f'  )'
    )


def _text_s(text: str, x: float, y: float, size: float = 1.524, bold: bool = False) -> str:
    b = " bold" if bold else ""
    escaped = text.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n")
    return (
        f'  (text "{escaped}" (exclude_from_sim no) (at {x:.2f} {y:.2f} 0)\n'
        f'    (effects (font (size {size:.3f} {size:.3f}){b}) (justify left top))\n'
        f'    (uuid "{uid(f"txt:{x}:{y}:{text[:20]}")}")\n'
        f'  )'
    )


def generate_kicad_sch(pins: dict[str, int]) -> Path:
    """Build exact 2.54mm-grid KiCad 9.0.6 schematic for ScaleMind AI."""
    # Component center coordinates (ALL exact integer multiples of 2.54 mm!)
    j1_x, j1_y = g(20), g(42)    # Load Cell 4-Wire (50.80, 106.68)
    u2_x, u2_y = g(50), g(44)    # HX711 Green Module (127.00, 111.76)
    u1_x, u1_y = g(90), g(44)    # ESP32 DevKit V1 (228.60, 111.76)
    j2_x, j2_y = g(138), g(34)   # DS18B20 Probe (350.52, 86.36)

    elements: list[str] = []

    # --- Main Components ---
    elements.append(_sym_inst("ScaleMind:LoadCell_4Wire", "J1", "TAL220_YZC131_5kg", j1_x, j1_y,
                              ref_off=(0, -15.24), val_off=(0, 15.24), pin_nums=["1", "2", "3", "4"]))
    elements.append(_sym_inst("ScaleMind:HX711_Module_Green", "U2", "HX711_Green_PCB", u2_x, u2_y,
                              ref_off=(0, -20.32), val_off=(0, 20.32),
                              pin_nums=[str(i) for i in range(1, 11)]))
    elements.append(_sym_inst("ScaleMind:ESP32_DevKit_V1", "U1", "ESP32_DevKit_V1_30Pin", u1_x, u1_y,
                              ref_off=(0, -27.94), val_off=(0, 27.94),
                              pin_nums=[str(i) for i in range(1, 10)]))
    elements.append(_sym_inst("ScaleMind:DS18B20_Probe", "J2", "DS18B20_Probe", j2_x, j2_y,
                              ref_off=(0, -10.16), val_off=(0, 10.16), pin_nums=["1", "2", "3"]))

    # --- Wire J1 (Load Cell) -> U2 (HX711) ---
    # Note: pin_world(sx, sy, px, py) = (sx + px, sy - py)
    lc_pairs = [
        (g(3), 12.70, "LC_E+"),   # RED_E+ -> E+
        (g(1), 7.62,  "LC_E-"),   # BLK_E- -> E-
        (-g(1), 2.54, "LC_A-"),   # WHT_A- -> A-
        (-g(3), -2.54, "LC_A+"),  # GRN_A+ -> A+
    ]
    for j1_py, u2_py, lbl in lc_pairs:
        x_start, y_start = j1_x + 17.78, j1_y - j1_py
        x_end, y_end = u2_x - 20.32, u2_y - u2_py
        xm = round((x_start + x_end) / 2 / GRID) * GRID
        elements.append(_wire_s(x_start, y_start, xm, y_start, lbl + "a"))
        if abs(y_start - y_end) > 0.01:
            elements.append(_wire_s(xm, y_start, xm, y_end, lbl + "b"))
        elements.append(_wire_s(xm, y_end, x_end, y_end, lbl + "c"))
        elements.append(_lbl_s(lbl, xm + 2.54, y_end))

    # No-Connect on unused HX711 B- / B+
    elements.append(_nc_s(u2_x - 20.32, u2_y - (-7.62)))
    elements.append(_nc_s(u2_x - 20.32, u2_y - (-12.70)))

    # --- Power & GND on U2 (HX711) ---
    u2_vcc_x, u2_vcc_y = u2_x + 20.32, u2_y - 10.16
    u2_gnd_x, u2_gnd_y = u2_x + 20.32, u2_y - (-10.16)
    elements.append(_wire_s(u2_vcc_x, u2_vcc_y, u2_vcc_x + g(2), u2_vcc_y))
    elements.append(_wire_s(u2_vcc_x + g(2), u2_vcc_y, u2_vcc_x + g(2), u2_vcc_y - g(2)))
    elements.append(_sym_inst("power:+3V3", "#PWR01", "+3V3", u2_vcc_x + g(2), u2_vcc_y - g(2),
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))
    elements.append(_wire_s(u2_gnd_x, u2_gnd_y, u2_gnd_x + g(2), u2_gnd_y))
    elements.append(_wire_s(u2_gnd_x + g(2), u2_gnd_y, u2_gnd_x + g(2), u2_gnd_y + g(2)))
    elements.append(_sym_inst("power:GND", "#PWR02", "GND", u2_gnd_x + g(2), u2_gnd_y + g(2),
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # --- Wire U2 (HX711 DT/SCK) -> U1 (ESP32 GPIO 26 / GPIO 25) ---
    for u2_py, u1_py, lbl in [(2.54, 5.08, "HX711_DOUT"), (-2.54, 0.00, "HX711_SCK")]:
        x1, y1 = u2_x + 20.32, u2_y - u2_py
        x2, y2 = u1_x - 25.40, u1_y - u1_py
        xm = round((x1 + x2) / 2 / GRID) * GRID
        elements.append(_wire_s(x1, y1, xm, y1, lbl + "1"))
        if abs(y1 - y2) > 0.01:
            elements.append(_wire_s(xm, y1, xm, y2, lbl + "2"))
        elements.append(_wire_s(xm, y2, x2, y2, lbl + "3"))
        elements.append(_lbl_s(lbl, xm - 5.08, y1))

    # --- Power & GND on U1 (ESP32 Left) ---
    u1_3v3_x, u1_3v3_y = u1_x - 25.40, u1_y - 12.70
    u1_vin_x, u1_vin_y = u1_x - 25.40, u1_y - (-10.16)
    u1_gnd_x, u1_gnd_y = u1_x - 25.40, u1_y - (-15.24)
    elements.append(_wire_s(u1_3v3_x, u1_3v3_y, u1_3v3_x - g(2), u1_3v3_y))
    elements.append(_wire_s(u1_3v3_x - g(2), u1_3v3_y, u1_3v3_x - g(2), u1_3v3_y - g(2)))
    elements.append(_sym_inst("power:+3V3", "#PWR03", "+3V3", u1_3v3_x - g(2), u1_3v3_y - g(2),
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))
    # PWR_FLAG on +3V3 and GND so KiCad ERC passes power_in driven check!
    elements.append(_junc_s(u1_3v3_x - g(2), u1_3v3_y))
    elements.append(_sym_inst("power:PWR_FLAG", "#FLG01", "PWR_FLAG", u1_3v3_x - g(2), u1_3v3_y,
                              ref_off=(0, -2), val_off=(-6.35, 0), pin_nums=["1"], hide_ref=True))

    elements.append(_nc_s(u1_vin_x, u1_vin_y))  # USB-powered on DevKit V1

    elements.append(_wire_s(u1_gnd_x, u1_gnd_y, u1_gnd_x - g(2), u1_gnd_y))
    elements.append(_wire_s(u1_gnd_x - g(2), u1_gnd_y, u1_gnd_x - g(2), u1_gnd_y + g(2)))
    elements.append(_sym_inst("power:GND", "#PWR04", "GND", u1_gnd_x - g(2), u1_gnd_y + g(2),
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))
    elements.append(_junc_s(u1_gnd_x - g(2), u1_gnd_y))
    elements.append(_sym_inst("power:PWR_FLAG", "#FLG02", "PWR_FLAG", u1_gnd_x - g(2), u1_gnd_y,
                              ref_off=(0, -2), val_off=(-6.35, 0), pin_nums=["1"], hide_ref=True))

    # --- DS18B20 (GPIO 16 / RX2) + R1 4.7k pull-up to +3V3 ---
    dq_x1, dq_y1 = u1_x + 25.40, u1_y - 12.70
    dq_x2, dq_y2 = j2_x - 15.24, j2_y
    r1_x = dq_x1 + g(12)
    elements.append(_wire_s(dq_x1, dq_y1, dq_x1 + g(6), dq_y1, "dq1"))
    elements.append(_wire_s(dq_x1 + g(6), dq_y1, dq_x1 + g(6), dq_y2, "dq2"))
    elements.append(_wire_s(dq_x1 + g(6), dq_y2, r1_x, dq_y2, "dq3a"))
    elements.append(_wire_s(r1_x, dq_y2, dq_x2, dq_y2, "dq3b"))
    elements.append(_lbl_s("DS18B20_DQ", dq_x1 + g(7), dq_y2))

    # R1 4.7k pull-up at r1_x
    elements.append(_junc_s(r1_x, dq_y2))
    elements.append(_sym_inst("Device:R", "R1", "4.7k", r1_x, dq_y2 - 5.08,
                              ref_off=(3.2, -1.2), val_off=(3.2, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:+3V3", "#PWR05", "+3V3", r1_x, dq_y2 - 10.16,
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))

    # DS18B20 VDD (+3V3) & GND
    j2_vdd_x, j2_vdd_y = j2_x - 15.24, j2_y - 5.08
    j2_gnd_x, j2_gnd_y = j2_x - 15.24, j2_y - (-5.08)
    elements.append(_wire_s(j2_vdd_x, j2_vdd_y, j2_vdd_x - g(2), j2_vdd_y))
    elements.append(_sym_inst("power:+3V3", "#PWR06", "+3V3", j2_vdd_x - g(2), j2_vdd_y,
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))
    elements.append(_wire_s(j2_gnd_x, j2_gnd_y, j2_gnd_x - g(2), j2_gnd_y))
    elements.append(_sym_inst("power:GND", "#PWR07", "GND", j2_gnd_x - g(2), j2_gnd_y,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # --- SW1 Button (GPIO 27) + R4 10k pull-up + C3 100nF opt debounce ---
    btn_x1, btn_y = u1_x + 25.40, u1_y - 5.08
    r4_x = btn_x1 + g(8)
    c3_x = btn_x1 + g(14)
    sw_x = btn_x1 + g(20)
    elements.append(_wire_s(btn_x1, btn_y, r4_x, btn_y, "btn_bus1"))
    elements.append(_wire_s(r4_x, btn_y, c3_x, btn_y, "btn_bus2"))
    elements.append(_wire_s(c3_x, btn_y, sw_x, btn_y, "btn_bus3"))
    elements.append(_lbl_s("BTN_INTERACT", btn_x1 + g(2), btn_y))

    elements.append(_junc_s(r4_x, btn_y))
    elements.append(_sym_inst("Device:R", "R4", "10k", r4_x, btn_y - 5.08,
                              ref_off=(-4.0, -1.2), val_off=(-4.0, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:+3V3", "#PWR08", "+3V3", r4_x, btn_y - 10.16,
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))

    elements.append(_junc_s(c3_x, btn_y))
    elements.append(_sym_inst("Device:C", "C3", "100nF_OPT", c3_x, btn_y + 5.08,
                              ref_off=(3.2, -1.2), val_off=(3.2, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:GND", "#PWR09", "GND", c3_x, btn_y + 10.16,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    elements.append(_sym_inst("Switch:SW_Push", "SW1", "TACT_6x6", sw_x, btn_y + 5.08,
                              ref_off=(4.0, -1.2), val_off=(4.0, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:GND", "#PWR10", "GND", sw_x, btn_y + 10.16,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # --- Status LEDs (GPIO 2 BT + GPIO 15 Temp) ---
    # D1 BT: GPIO2 -> R2 330R -> D1 Blue -> GND
    l1_x1, l1_y = u1_x + 25.40, u1_y - (-5.08)
    r2_x = l1_x1 + g(6)
    d1_x = l1_x1 + g(12)
    elements.append(_wire_s(l1_x1, l1_y, r2_x, l1_y, "led1_a"))
    elements.append(_lbl_s("LED_BT", l1_x1 + g(1), l1_y))
    elements.append(_sym_inst("Device:R", "R2", "330R", r2_x, l1_y + 5.08,
                              ref_off=(3.0, -1.2), val_off=(3.0, 1.2), pin_nums=["1", "2"]))
    elements.append(_wire_s(r2_x, l1_y + 10.16, d1_x, l1_y + 10.16))
    elements.append(_wire_s(d1_x, l1_y + 10.16, d1_x, l1_y + 12.70))
    elements.append(_sym_inst("Device:LED", "D1", "LED_BLUE", d1_x, l1_y + 17.78,
                              ref_off=(4.5, -1.2), val_off=(4.5, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:GND", "#PWR11", "GND", d1_x, l1_y + 22.86,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # D2 Temp: GPIO15 -> R3 330R -> D2 Green -> GND
    l2_x1, l2_y = u1_x + 25.40, u1_y - (-12.70)
    r3_x = l2_x1 + g(20)
    d2_x = l2_x1 + g(26)
    elements.append(_wire_s(l2_x1, l2_y, r3_x, l2_y, "led2_a"))
    elements.append(_lbl_s("LED_TEMP", l2_x1 + g(1), l2_y))
    elements.append(_sym_inst("Device:R", "R3", "330R", r3_x, l2_y + 5.08,
                              ref_off=(3.0, -1.2), val_off=(3.0, 1.2), pin_nums=["1", "2"]))
    elements.append(_wire_s(r3_x, l2_y + 10.16, d2_x, l2_y + 10.16))
    elements.append(_wire_s(d2_x, l2_y + 10.16, d2_x, l2_y + 12.70))
    elements.append(_sym_inst("Device:LED", "D2", "LED_GREEN", d2_x, l2_y + 17.78,
                              ref_off=(4.5, -1.2), val_off=(4.5, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("power:GND", "#PWR12", "GND", d2_x, l2_y + 22.86,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # --- Power Decoupling Bank (C1 100nF, C2 47uF near HX711 +3V3 rail) ---
    dc_y = g(72)
    c1_x = g(36)
    c2_x = g(44)
    elements.append(_sym_inst("power:+3V3", "#PWR13", "+3V3", c1_x, dc_y,
                              ref_off=(0, 3), val_off=(0, -3.81), pin_nums=["1"], hide_ref=True))
    elements.append(_wire_s(c1_x, dc_y, c2_x, dc_y, "dc_top"))
    elements.append(_junc_s(c1_x, dc_y))
    elements.append(_sym_inst("Device:C", "C1", "100nF", c1_x, dc_y + 5.08,
                              ref_off=(3.2, -1.2), val_off=(3.2, 1.2), pin_nums=["1", "2"]))
    elements.append(_sym_inst("Device:C", "C2", "47uF_16V", c2_x, dc_y + 5.08,
                              ref_off=(3.2, -1.2), val_off=(3.2, 1.2), pin_nums=["1", "2"]))
    elements.append(_wire_s(c1_x, dc_y + 10.16, c2_x, dc_y + 10.16, "dc_bot"))
    elements.append(_junc_s(c1_x, dc_y + 10.16))
    elements.append(_sym_inst("power:GND", "#PWR14", "GND", c1_x, dc_y + 10.16,
                              ref_off=(0, 6), val_off=(0, 3.81), pin_nums=["1"], hide_ref=True))

    # --- Engineering Notes directly inside KiCad schematic ---
    elements.append(_text_s("SCALEMIND AI  -  SCALE-SAMHL32D  (KICAD 9.0 NATIVE SCHEMATIC)", g(12), g(12), size=2.8, bold=True))
    elements.append(_text_s(
        "HARDWARE NOTES (Verified against firmware/main/include/board_pins.h, fw v1.3.0):\n"
        "* HX711 Green PCB (Indonesian Market): Default Pin 15 (RATE) is tied to GND (10 SPS).\n"
        "  REQUIRED MOD FOR 80 SPS: Lift/cut Pin 15 (RATE) trace from GND and jumper to DVDD/VCC.\n"
        "* Supply Mode: Recommended +3V3 directly to HX711 VCC (safe 3.3V logic on GPIO 26).\n"
        "  Optional 5V Mode: Add voltage divider R5=1k (series) + R6=2k (to GND) on HX711 DT -> GPIO 26.\n"
        "* GPIO 27 (SW1): Internal pull-up DISABLED in firmware. External R4 (10k to +3V3) is MANDATORY.\n"
        "* GPIO 15 (D2 TEMP): Strapping pin MTDO - do not pull strongly LOW at boot.\n"
        "* GPIO 2 (D1 BT): Also connected to ESP32 DevKit V1 onboard blue LED.",
        g(12), g(90), size=1.524
    ))

    content = f"""(kicad_sch
  (version 20250114)
  (generator "eeschema")
  (generator_version "9.0")
  (uuid "{uid('root')}")
  (paper "A3")
  (title_block
    (title "ScaleMind AI - Smart Scale Main Schematic")
    (date "2026-12-22")
    (rev "v1.3.0")
    (company "Samsara HomeLab")
    (comment 1 "Device Name: Scale-SamHL32D (SPP + BLE GATT 20 Hz)")
    (comment 2 "MCU: ESP32 DevKit V1 (30-Pin) + HX711 Green PCB (80 SPS Mod) + DS18B20")
    (comment 3 "Source of Truth: firmware/main/include/board_pins.h")
  )
{build_lib_symbols()}
""" + "\n".join(elements) + f"""
  (sheet_instances
    (path "/" (page "1"))
  )
)
"""
    sch_path = KICAD_DIR / f"{PROJ_NAME}.kicad_sch"
    sch_path.write_text(content, encoding="utf-8")
    return sch_path


def generate_kicad_pro() -> Path:
    pro = {
        "board": {"3dviewports": [], "design_settings": {"defaults": {}, "rules": {}}},
        "boards": [],
        "cvpcb": {"equivalence_files": []},
        "libraries": {"pinned_footprint_libs": [], "pinned_symbol_libs": []},
        "meta": {"filename": f"{PROJ_NAME}.kicad_pro", "version": 1},
        "net_settings": {"classes": [{"name": "Default", "track_width": 0.25, "via_diameter": 0.6, "via_drill": 0.3}]},
        "pcbnew": {"last_paths": {}, "page_layout_descr_file": ""},
        "schematic": {
            "annotate_start_num": 0,
            "drawing": {"default_line_thickness": 6.0, "default_text_size": 50.0, "pin_symbol_size": 0.0},
            "legacy_lib_dir": "",
            "legacy_lib_list": [],
            "meta": {"version": 1},
            "ngspice": {},
            "page_layout_descr_file": "",
            "plot_directory": "",
            "spice_current_sheet_as_root": False,
        },
        "sheets": [[uid("root"), ""]],
        "text_variables": {},
    }
    pro_path = KICAD_DIR / f"{PROJ_NAME}.kicad_pro"
    pro_path.write_text(json.dumps(pro, indent=2), encoding="utf-8")
    return pro_path


def main() -> int:
    KICAD_DIR.mkdir(parents=True, exist_ok=True)
    pins = verify_board_pins_h()
    pro_path = generate_kicad_pro()
    sch_path = generate_kicad_sch(pins)
    print(f"[OK] Verified board_pins.h: {pins}")
    print(f"[OK] Generated {pro_path} ({pro_path.stat().st_size:,} B)")
    print(f"[OK] Generated {sch_path} ({sch_path.stat().st_size:,} B)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
