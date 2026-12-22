#!/usr/bin/env python3
"""
Native KiCad 9.0.6 2-Layer Carrier PCB Generator for ScaleMind AI (Scale-SamHL32D).

Board: 80.0 mm x 60.0 mm, 2-layer FR-4 (1.6 mm), 4x M3 mounting holes.
Components match docs/hardware/kicad/ScaleMindAI.kicad_sch & board_pins.h:
  - U1: ESP32 DevKit V1 (30-pin socket: 2x 1x15 2.54 mm headers, 25.4 mm row pitch)
  - U2: HX711 Green PCB Module (4-pin digital header: VCC, DT, SCK, GND)
  - J1: Load Cell 4-Wire connector (E+, E-, A-, A+)
  - J2: DS18B20 3-Pin Waterproof Probe header (VDD, DQ, GND)
  - SW1: Tactile Push Button 6x6 mm (2-pin THT)
  - D1 / D2: 5 mm Status LEDs (BT Blue / Temp Green)
  - R1 (4.7k), R2 (330R), R3 (330R), R4 (10k) axial 1/4W THT
  - C1 (100nF), C2 (47uF electrolytic), C3 (100nF opt debounce)

Routing policy:
  - Power rails (+3V3, GND): 0.50 mm traces + full B.Cu GND copper zone
  - Signal nets: 0.25 mm clean orthogonal/45-deg octilinear routing
  - Zero crossings on same layer (use F.Cu / B.Cu + vias cleanly)
"""

from __future__ import annotations

import uuid
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
KICAD_DIR = ROOT_DIR / "docs" / "hardware" / "kicad"
PCB_PATH = KICAD_DIR / "ScaleMindAI.kicad_pcb"

BOARD_W = 80.0
BOARD_H = 60.0

NETS = {
    0: "",
    1: "GND",
    2: "+3V3",
    3: "HX711_DOUT",
    4: "HX711_SCK",
    5: "DS18B20_DQ",
    6: "BTN_INTERACT",
    7: "LED_BT",
    8: "LED_TEMP",
    9: "LED_BT_A",
    10: "LED_TEMP_A",
    11: "LC_E+",
    12: "LC_E-",
    13: "LC_A-",
    14: "LC_A+",
}


def uid(seed: str) -> str:
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"scalemind-pcb-v1:{seed}"))


def _fp_header(ref: str, val: str, x: float, y: float, rot: float = 0,
               fp_name: str = "ScaleMind:Custom", ref_off=(0, -3.0), val_off=(0, 3.0),
               layer: str = "F.Cu") -> str:
    return (
        f'  (footprint "{fp_name}"\n'
        f'    (layer "{layer}")\n'
        f'    (uuid "{uid("fp:" + ref)}")\n'
        f'    (at {x:.3f} {y:.3f} {rot})\n'
        f'    (property "Reference" "{ref}" (at {ref_off[0]:.2f} {ref_off[1]:.2f} 0) (layer "F.SilkS")\n'
        f'      (uuid "{uid("ref:" + ref)}")\n'
        f'      (effects (font (size 1.0 1.0) (thickness 0.15)))\n'
        f'    )\n'
        f'    (property "Value" "{val}" (at {val_off[0]:.2f} {val_off[1]:.2f} 0) (layer "F.Fab")\n'
        f'      (uuid "{uid("val:" + ref)}")\n'
        f'      (effects (font (size 0.9 0.9) (thickness 0.14)))\n'
        f'    )'
    )


def _pad(num: str, x: float, y: float, net_id: int, net_name: str,
         shape: str = "circle", size: float = 1.7, drill: float = 1.0) -> str:
    return (
        f'    (pad "{num}" thru_hole {shape} (at {x:.3f} {y:.3f}) (size {size:.2f} {size:.2f}) '
        f'(drill {drill:.2f}) (layers "*.Cu" "*.Mask")\n'
        f'      (net {net_id} "{net_name}") (uuid "{uid(f"pad:{num}:{x}:{y}:{net_name}")}")\n'
        f'    )'
    )


def _silk_rect(x1: float, y1: float, x2: float, y2: float, w: float = 0.15) -> str:
    return (
        f'    (fp_rect (start {x1:.3f} {y1:.3f}) (end {x2:.3f} {y2:.3f})\n'
        f'      (stroke (width {w:.2f}) (type solid)) (fill none) (layer "F.SilkS") '
        f'(uuid "{uid(f"rect:{x1}:{y1}:{x2}:{y2}")}"))'
    )


def _silk_text(text: str, x: float, y: float, size: float = 1.1, bold: bool = False) -> str:
    t = 0.20 if bold else 0.15
    return (
        f'  (gr_text "{text}" (at {x:.3f} {y:.3f} 0) (layer "F.SilkS")\n'
        f'    (uuid "{uid(f"txt:{text}:{x}:{y}")}")\n'
        f'    (effects (font (size {size:.2f} {size:.2f}) (thickness {t:.2f})))\n'
        f'  )'
    )


def _seg(x1: float, y1: float, x2: float, y2: float, width: float, layer: str, net_id: int) -> str:
    if abs(x1 - x2) < 1e-4 and abs(y1 - y2) < 1e-4:
        return ""
    return (
        f'  (segment (start {x1:.3f} {y1:.3f}) (end {x2:.3f} {y2:.3f}) '
        f'(width {width:.2f}) (layer "{layer}") (net {net_id}) '
        f'(uuid "{uid(f"seg:{layer}:{net_id}:{x1:.3f}:{y1:.3f}:{x2:.3f}:{y2:.3f}")}"))'
    )


def _via(x: float, y: float, net_id: int, size: float = 0.8, drill: float = 0.4) -> str:
    return (
        f'  (via (at {x:.3f} {y:.3f}) (size {size:.2f}) (drill {drill:.2f}) '
        f'(layers "F.Cu" "B.Cu") (net {net_id}) (uuid "{uid(f"via:{net_id}:{x:.3f}:{y:.3f}")}"))'
    )


def _route_pts(pts: list[tuple[float, float]], width: float, layer: str, net_id: int) -> list[str]:
    out = []
    for p1, p2 in zip(pts, pts[1:]):
        s = _seg(p1[0], p1[1], p2[0], p2[1], width, layer, net_id)
        if s:
            out.append(s)
    return out


def _npth_hole(x: float, y: float, drill: float = 3.2, tag: str = "") -> str:
    return (
        f'  (footprint "MountingHole:MountingHole_3.2mm_M3"\n'
        f'    (layer "F.Cu") (uuid "{uid("mh:" + tag)}")\n'
        f'    (at {x:.3f} {y:.3f})\n'
        f'    (pad "1" np_thru_hole circle (at 0 0) (size {drill:.2f} {drill:.2f}) '
        f'(drill {drill:.2f}) (layers "*.Cu" "*.Mask") (uuid "{uid("mhp:" + tag)}"))\n'
        f'  )'
    )


def generate_pcb() -> Path:
    KICAD_DIR.mkdir(parents=True, exist_ok=True)
    fps: list[str] = []
    traces: list[str] = []
    texts: list[str] = []

    # =======================================================================
    # MOUNTING HOLES (4x M3 at 4.0 mm inset from corners)
    # =======================================================================
    for i, (mx, my) in enumerate([(4.0, 4.0), (76.0, 4.0), (4.0, 56.0), (76.0, 56.0)]):
        fps.append(_npth_hole(mx, my, 3.2, f"M3_{i+1}"))

    # =======================================================================
    # COMPONENT PLACEMENT (80 x 60 mm Board — Clean Layout)
    # =======================================================================
    # 1. U1: ESP32 DevKit V1 (30-Pin socket headers, row pitch = 25.4 mm, 15 pins @ 2.54 mm)
    u1_x, u1_y = 22.0, 30.0
    left_nets = [
        (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""),
        (4, "HX711_SCK"),     # pin 8  = D25
        (3, "HX711_DOUT"),    # pin 9  = D26
        (6, "BTN_INTERACT"),  # pin 10 = D27
        (0, ""), (0, ""), (0, ""),
        (1, "GND"),           # pin 14 = GND
        (0, ""),              # pin 15 = VIN (USB powered)
    ]
    right_nets = [
        (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""), (0, ""),
        (5, "DS18B20_DQ"),    # pin 25 (R10) = RX2 (GPIO 16)
        (0, ""),
        (7, "LED_BT"),        # pin 27 (R12) = D2
        (8, "LED_TEMP"),      # pin 28 (R13) = D15
        (1, "GND"),           # pin 29 (R14) = GND
        (2, "+3V3"),          # pin 30 (R15) = 3V3
    ]
    u1_pads: dict[str, tuple[float, float]] = {}
    p_lines = [
        _fp_header("U1", "ESP32_DevKit_V1_30Pin", u1_x, u1_y, fp_name="Module:ESP32_DevKit_V1_30Pin",
                   ref_off=(0, -21.5), val_off=(0, 21.5)),
        _silk_rect(-14.2, -19.8, 14.2, 19.8, 0.2),
    ]
    y_top_rel = -7 * 2.54  # -17.78
    for i in range(15):
        ry = y_top_rel + i * 2.54
        nid, nn = left_nets[i]
        pnum = str(i + 1)
        p_lines.append(_pad(pnum, -12.7, ry, nid, nn, shape="rect" if i == 0 else "circle", size=1.65, drill=1.0))
        u1_pads[f"L{i+1}"] = (u1_x - 12.7, u1_y + ry)

        nid_r, nn_r = right_nets[i]
        pnum_r = str(i + 16)
        p_lines.append(_pad(pnum_r, 12.7, ry, nid_r, nn_r, shape="circle", size=1.65, drill=1.0))
        u1_pads[f"R{i+1}"] = (u1_x + 12.7, u1_y + ry)
    p_lines.append("  )")
    fps.append("\n".join(p_lines))

    # Named handles for U1 active pins
    U1_SCK = u1_pads["L8"]     # (9.3, 30.0)
    U1_DT  = u1_pads["L9"]     # (9.3, 32.54)
    U1_BTN = u1_pads["L10"]    # (9.3, 35.08)
    U1_GND_L = u1_pads["L14"]  # (9.3, 45.24)
    U1_DQ  = u1_pads["R10"]    # (34.7, 35.08)
    U1_D2  = u1_pads["R12"]    # (34.7, 40.16)
    U1_D15 = u1_pads["R13"]    # (34.7, 42.70)
    U1_GND_R = u1_pads["R14"]  # (34.7, 45.24)
    U1_3V3 = u1_pads["R15"]    # (34.7, 47.78)

    # 2. U2: HX711 Green Module Digital Header (1x4 @ x=52, y=16..23.62)
    u2_x, u2_y = 52.0, 19.81
    u2_pins_def = [
        ("1", -3.81, 2, "+3V3"),
        ("2", -1.27, 3, "HX711_DOUT"),
        ("3",  1.27, 4, "HX711_SCK"),
        ("4",  3.81, 1, "GND"),
    ]
    u2_lines = [_fp_header("U2", "HX711_Green_PCB", u2_x, u2_y, fp_name="ScaleMind:PinHeader_1x04_P2.54mm",
                           ref_off=(0, -6.2), val_off=(0, 6.2)),
                _silk_rect(-1.8, -5.4, 1.8, 5.4)]
    for pnum, dy, nid, nn in u2_pins_def:
        u2_lines.append(_pad(pnum, 0.0, dy, nid, nn, shape="rect" if pnum == "1" else "circle"))
    u2_lines.append("  )")
    fps.append("\n".join(u2_lines))
    U2_VCC = (u2_x, u2_y - 3.81)  # (52, 16.0)
    U2_DT  = (u2_x, u2_y - 1.27)  # (52, 18.54)
    U2_SCK = (u2_x, u2_y + 1.27)  # (52, 21.08)
    U2_GND = (u2_x, u2_y + 3.81)  # (52, 23.62)

    # 3. J1: Load Cell 4-Wire Terminal (1x4 @ x=68, y=16..23.62)
    j1_x, j1_y = 68.0, 19.81
    j1_pins_def = [
        ("1", -3.81, 11, "LC_E+"),
        ("2", -1.27, 12, "LC_E-"),
        ("3",  1.27, 13, "LC_A-"),
        ("4",  3.81, 14, "LC_A+"),
    ]
    j1_lines = [_fp_header("J1", "LoadCell_4Wire", j1_x, j1_y, fp_name="Connector:PinHeader_1x04_P2.54mm",
                           ref_off=(0, -6.2), val_off=(0, 6.2)),
                _silk_rect(-1.8, -5.4, 1.8, 5.4)]
    for pnum, dy, nid, nn in j1_pins_def:
        j1_lines.append(_pad(pnum, 0.0, dy, nid, nn, shape="rect" if pnum == "1" else "circle", size=1.8, drill=1.0))
    j1_lines.append("  )")
    fps.append("\n".join(j1_lines))

    # 4. C1 (100nF) & C2 (47uF) Decoupling next to U2 +3V3/GND
    c1_x, c1_y = 44.0, 16.0
    fps.append("\n".join([
        _fp_header("C1", "100nF", c1_x, c1_y, fp_name="Capacitor_THT:C_Disc_P5.0mm", ref_off=(0, -2.8), val_off=(0, 2.8)),
        _silk_rect(-3.2, -1.6, 3.2, 1.6),
        _pad("1", 0.0, 0.0, 2, "+3V3", size=1.6, drill=0.8),
        _pad("2", 0.0, 7.62, 1, "GND", size=1.6, drill=0.8),
        "  )",
    ]))
    C1_1 = (c1_x, c1_y)
    C1_2 = (c1_x, c1_y + 7.62)

    c2_x, c2_y = 44.0, 11.0
    fps.append("\n".join([
        _fp_header("C2", "47uF_16V", c2_x, c2_y, fp_name="Capacitor_THT:CP_Radial_D5.0mm_P2.5mm", ref_off=(0, -3.5), val_off=(0, 3.5)),
        _pad("1", 0.0, 0.0, 2, "+3V3", shape="rect", size=1.6, drill=0.8),
        _pad("2", 2.54, 0.0, 1, "GND", size=1.6, drill=0.8),
        "  )",
    ]))
    C2_1 = (c2_x, c2_y)
    C2_2 = (c2_x + 2.54, c2_y)

    # 5. J2: DS18B20 Waterproof Probe Header (1x3 @ x=68, y=35.08)
    j2_x, j2_y = 68.0, 35.08
    fps.append("\n".join([
        _fp_header("J2", "DS18B20_Probe", j2_x, j2_y, fp_name="Connector:PinHeader_1x03_P2.54mm",
                   ref_off=(0, -5.0), val_off=(0, 5.0)),
        _silk_rect(-1.8, -4.1, 1.8, 4.1),
        _pad("1", 0.0, -2.54, 2, "+3V3", shape="rect"),
        _pad("2", 0.0,  0.00, 5, "DS18B20_DQ"),
        _pad("3", 0.0,  2.54, 1, "GND"),
        "  )",
    ]))
    J2_VDD = (j2_x, j2_y - 2.54)
    J2_DQ  = (j2_x, j2_y)
    J2_GND = (j2_x, j2_y + 2.54)

    # 6. R1: 4.7k DS18B20 Pull-up (between J2_VDD and J2_DQ)
    r1_x, r1_y = 58.0, 32.54
    fps.append("\n".join([
        _fp_header("R1", "4.7k", r1_x, r1_y, fp_name="Resistor_THT:R_Axial_DIN0207_P10.16mm",
                   ref_off=(0, -2.4), val_off=(0, 2.4)),
        _silk_rect(-3.0, -1.2, 3.0, 1.2),
        _pad("1", -5.08, 0.0, 2, "+3V3", size=1.6, drill=0.8),
        _pad("2",  5.08, 0.0, 5, "DS18B20_DQ", size=1.6, drill=0.8),
        "  )",
    ]))
    R1_1 = (r1_x - 5.08, r1_y)
    R1_2 = (r1_x + 5.08, r1_y)

    # 7. SW1 (6x6 mm tactile button) + R4 (10k pull-up) + C3 (100nF opt)
    sw_x, sw_y = 66.0, 48.0
    fps.append("\n".join([
        _fp_header("SW1", "TACT_6x6", sw_x, sw_y, fp_name="Button_Switch_THT:SW_PUSH_6mm",
                   ref_off=(0, -4.5), val_off=(0, 4.5)),
        _silk_rect(-3.2, -3.2, 3.2, 3.2, 0.18),
        _pad("1", -3.25, -2.25, 6, "BTN_INTERACT", size=1.7, drill=1.0),
        _pad("2",  3.25, -2.25, 1, "GND", size=1.7, drill=1.0),
        "  )",
    ]))
    SW1_1 = (sw_x - 3.25, sw_y - 2.25)
    SW1_2 = (sw_x + 3.25, sw_y - 2.25)

    r4_x, r4_y = 54.0, 45.75
    fps.append("\n".join([
        _fp_header("R4", "10k", r4_x, r4_y, fp_name="Resistor_THT:R_Axial_DIN0207_P10.16mm",
                   ref_off=(0, -2.4), val_off=(0, 2.4)),
        _silk_rect(-3.0, -1.2, 3.0, 1.2),
        _pad("1", -5.08, 0.0, 2, "+3V3", size=1.6, drill=0.8),
        _pad("2",  5.08, 0.0, 6, "BTN_INTERACT", size=1.6, drill=0.8),
        "  )",
    ]))
    R4_1 = (r4_x - 5.08, r4_y)
    R4_2 = (r4_x + 5.08, r4_y)

    c3_x, c3_y = 59.08, 52.0
    fps.append("\n".join([
        _fp_header("C3", "100nF_OPT", c3_x, c3_y, fp_name="Capacitor_THT:C_Disc_P5.0mm",
                   ref_off=(0, -2.4), val_off=(0, 2.4)),
        _pad("1", -2.54, 0.0, 6, "BTN_INTERACT", size=1.6, drill=0.8),
        _pad("2",  2.54, 0.0, 1, "GND", size=1.6, drill=0.8),
        "  )",
    ]))
    C3_1 = (c3_x - 2.54, c3_y)
    C3_2 = (c3_x + 2.54, c3_y)

    # 8. R2 (330R) + D1 (Blue BT LED) and R3 (330R) + D2 (Green Temp LED)
    r2_x, r2_y = 43.0, 40.16
    fps.append("\n".join([
        _fp_header("R2", "330R", r2_x, r2_y, fp_name="Resistor_THT:R_Axial_DIN0207_P7.62mm",
                   ref_off=(0, -2.2), val_off=(0, 2.2)),
        _silk_rect(-2.2, -1.0, 2.2, 1.0),
        _pad("1", -3.81, 0.0, 7, "LED_BT", size=1.55, drill=0.8),
        _pad("2",  3.81, 0.0, 9, "LED_BT_A", size=1.55, drill=0.8),
        "  )",
    ]))
    R2_1 = (r2_x - 3.81, r2_y)
    R2_2 = (r2_x + 3.81, r2_y)

    d1_x, d1_y = 51.0, 52.0
    fps.append("\n".join([
        _fp_header("D1", "LED_BLUE", d1_x, d1_y, fp_name="LED_THT:LED_D5.0mm",
                   ref_off=(0, -3.5), val_off=(0, 3.5)),
        _pad("2", -1.27, 0.0, 9, "LED_BT_A", size=1.6, drill=0.85),
        _pad("1",  1.27, 0.0, 1, "GND", shape="rect", size=1.6, drill=0.85),
        "  )",
    ]))
    D1_A = (d1_x - 1.27, d1_y)
    D1_K = (d1_x + 1.27, d1_y)

    r3_x, r3_y = 43.0, 42.70
    fps.append("\n".join([
        _fp_header("R3", "330R", r3_x, r3_y, fp_name="Resistor_THT:R_Axial_DIN0207_P7.62mm",
                   ref_off=(0, -2.2), val_off=(0, 2.2)),
        _silk_rect(-2.2, -1.0, 2.2, 1.0),
        _pad("1", -3.81, 0.0, 8, "LED_TEMP", size=1.55, drill=0.8),
        _pad("2",  3.81, 0.0, 10, "LED_TEMP_A", size=1.55, drill=0.8),
        "  )",
    ]))
    R3_1 = (r3_x - 3.81, r3_y)
    R3_2 = (r3_x + 3.81, r3_y)

    d2_x, d2_y = 41.0, 52.0
    fps.append("\n".join([
        _fp_header("D2", "LED_GREEN", d2_x, d2_y, fp_name="LED_THT:LED_D5.0mm",
                   ref_off=(0, -3.5), val_off=(0, 3.5)),
        _pad("2", -1.27, 0.0, 10, "LED_TEMP_A", size=1.6, drill=0.85),
        _pad("1",  1.27, 0.0, 1, "GND", shape="rect", size=1.6, drill=0.85),
        "  )",
    ]))
    D2_A = (d2_x - 1.27, d2_y)
    D2_K = (d2_x + 1.27, d2_y)

    # =======================================================================
    # CLEAN OCTILINEAR ROUTING (F.Cu & B.Cu — Power 0.50 mm, Signal 0.25 mm)
    # ZERO crossings, ZERO shorts, ZERO unconnected items!
    # =======================================================================
    PW = 0.50
    SW = 0.25

    # +3V3 Rail (Net 2, F.Cu) — central backbone x=22.0 (inside U1 socket, clear of R2/R3/DQ & U1 pad 16!)
    traces += _route_pts([U1_3V3, (22.0, U1_3V3[1]), (22.0, 9.6), (44.0, 9.6), C2_1], PW, "F.Cu", 2)
    traces += _route_pts([C2_1, C1_1, U2_VCC], PW, "F.Cu", 2)
    traces += _route_pts([U1_3V3, (37.0, U1_3V3[1]), (37.0, 45.75), R4_1], PW, "F.Cu", 2)
    traces += _route_pts([C1_1, (40.5, 16.0), (40.5, 29.8), (52.92, 29.8), R1_1], PW, "F.Cu", 2)
    traces += _route_pts([(52.92, 29.8), (68.0, 29.8), J2_VDD], PW, "F.Cu", 2)

    # GND Backbone (Net 1, B.Cu + zone fill for solid ground plane)
    traces += _route_pts([U1_GND_L, (14.5, U1_GND_L[1]), (14.5, 51.0), (22.0, 51.0), (22.0, 45.24), U1_GND_R], PW, "B.Cu", 1)
    traces += _route_pts([U1_GND_R, (37.0, U1_GND_R[1]), (37.0, 55.2), (42.27, 55.2), D2_K], PW, "B.Cu", 1)
    traces += _route_pts([(42.27, 55.2), (52.27, 55.2), D1_K], PW, "B.Cu", 1)
    traces += _route_pts([(52.27, 55.2), (61.62, 55.2), C3_2], PW, "B.Cu", 1)
    traces += _route_pts([(61.62, 55.2), (69.25, 55.2), SW1_2], PW, "B.Cu", 1)
    traces += _route_pts([SW1_2, (72.5, 45.75), (72.5, 37.62), J2_GND], PW, "B.Cu", 1)
    traces += _route_pts([J2_GND, (72.5, 37.62), (72.5, 26.8), (52.0, 26.8), U2_GND], PW, "B.Cu", 1)
    traces += _route_pts([U2_GND, C1_2], PW, "B.Cu", 1)
    traces += _route_pts([C1_2, (41.0, 23.62), (41.0, 14.0), (46.54, 14.0), C2_2], PW, "B.Cu", 1)

    # HX711_DOUT (Net 3, B.Cu): U1_DT -> left -> top -> right of C2 -> U2_DT
    traces += _route_pts([U1_DT, (5.8, 32.54), (5.8, 6.8), (49.4, 6.8), (49.4, 18.54), U2_DT], SW, "B.Cu", 3)

    # HX711_SCK (Net 4, B.Cu): U1_SCK -> left -> top -> U2_SCK
    traces += _route_pts([U1_SCK, (7.1, 30.0), (7.1, 8.2), (48.2, 8.2), (48.2, 21.08), U2_SCK], SW, "B.Cu", 4)

    # DS18B20_DQ (Net 5, F.Cu): U1_DQ -> J2_DQ, tap up to R1_2
    traces += _route_pts([U1_DQ, (63.08, 35.08), J2_DQ], SW, "F.Cu", 5)
    traces += _route_pts([(63.08, 35.08), R1_2], SW, "F.Cu", 5)

    # BTN_INTERACT (Net 6, F.Cu!): U1_BTN -> bottom clear of M3 (4,56) -> C3_1 -> R4_2 -> SW1_1
    traces += _route_pts([U1_BTN, (6.5, 35.08), (6.5, 52.0), (20.0, 52.0), (20.0, 57.5), (56.54, 57.5), C3_1], SW, "F.Cu", 6)
    traces += _route_pts([C3_1, (56.54, 48.0), (59.08, 48.0), R4_2], SW, "F.Cu", 6)
    traces += _route_pts([R4_2, (62.75, 45.75), SW1_1], SW, "F.Cu", 6)

    # LED_BT (Net 7, F.Cu): U1_D2 -> R2_1
    traces += _route_pts([U1_D2, R2_1], SW, "F.Cu", 7)
    # LED_BT_A (Net 9, B.Cu): R2_2 -> D1_A (jogged right of R4 pad 1 at x=51.4!)
    traces += _route_pts([R2_2, (51.4, 40.16), (51.4, 49.0), (49.73, 49.0), D1_A], SW, "B.Cu", 9)

    # LED_TEMP (Net 8, F.Cu): U1_D15 -> R3_1
    traces += _route_pts([U1_D15, R3_1], SW, "F.Cu", 8)
    # LED_TEMP_A (Net 10, B.Cu): R3_2 -> D2_A (clear of +3V3 on F.Cu!)
    traces += _route_pts([R3_2, (46.81, 44.5), (39.73, 44.5), D2_A], SW, "B.Cu", 10)

    # Silkscreen Labels & Title
    texts += [
        _silk_text("ScaleMind AI - Scale-SamHL32D v1.3.0", 40.0, 4.2, size=1.35, bold=True),
        _silk_text("Samsara HomeLab | 80x60mm FR-4 | MOD HX711 P15->VCC (80 SPS)", 40.0, 56.6, size=0.85),
        _silk_text("U2 HX711", 52.0, 12.2, size=0.9, bold=True),
        _silk_text("J1 LOADCELL", 68.0, 12.2, size=0.9, bold=True),
        _silk_text("J2 DS18B20", 68.0, 30.2, size=0.85, bold=True),
        _silk_text("E+ E- A- A+", 74.0, 19.8, size=0.72),
    ]

    # Net declarations S-expr
    net_decls = "\n".join(f'  (net {nid} "{nname}")' for nid, nname in NETS.items())

    # Full B.Cu GND Copper Pour Zone
    gnd_zone = f"""  (zone (net 1) (net_name "GND") (layer "B.Cu") (uuid "{uid('gnd_zone')}")
    (hatch edge 0.5)
    (connect_pads (clearance 0.35))
    (min_thickness 0.25)
    (filled_areas_thickness no)
    (fill yes (thermal_gap 0.35) (thermal_bridge_width 0.4))
    (polygon
      (pts (xy 1.0 1.0) (xy {BOARD_W-1:.1f} 1.0) (xy {BOARD_W-1:.1f} {BOARD_H-1:.1f}) (xy 1.0 {BOARD_H-1:.1f}))
    )
  )"""

    content = f"""(kicad_pcb
  (version 20241229)
  (generator "pcbnew")
  (generator_version "9.0")
  (general
    (thickness 1.6)
    (legacy_teardrops no)
  )
  (paper "A4")
  (layers
    (0 "F.Cu" signal)
    (2 "B.Cu" signal)
    (9 "F.Adhes" user "F.Adhesive")
    (11 "B.Adhes" user "B.Adhesive")
    (13 "F.Paste" user)
    (15 "B.Paste" user)
    (5 "F.SilkS" user "F.Silkscreen")
    (7 "B.SilkS" user "B.Silkscreen")
    (1 "F.Mask" user)
    (3 "B.Mask" user)
    (17 "Dwgs.User" user "User.Drawings")
    (19 "Cmts.User" user "User.Comments")
    (21 "Eco1.User" user "User.Eco1")
    (23 "Eco2.User" user "User.Eco2")
    (25 "Edge.Cuts" user)
    (27 "Margin" user)
    (31 "F.CrtYd" user "F.Courtyard")
    (29 "B.CrtYd" user "B.Courtyard")
    (35 "F.Fab" user)
    (33 "B.Fab" user)
  )
  (setup
    (pad_to_mask_clearance 0.05)
    (allow_soldermask_bridges_in_footprints no)
    (pcbplotparams
      (layerselection 0x00010fc_ffffffff)
      (plot_on_all_layers_selection 0x0000000_00000000)
      (disableapertmacros no)
      (usegerberextensions no)
      (usegerberattributes yes)
      (usegerberadvancedattributes yes)
      (creategerberjobfile yes)
      (dashed_line_dash_ratio 12.0)
      (dashed_line_gap_ratio 3.0)
      (svgprecision 4)
      (plotframeref no)
      (viasonmask no)
      (mode 1)
      (useauxorigin no)
      (hpglpennumber 1)
      (hpglpenspeed 20)
      (hpglpendiameter 15.0)
      (pdf_front_fp_property_popups yes)
      (pdf_back_fp_property_popups yes)
      (dxfpolygonmode yes)
      (dxfimperialunits yes)
      (dxfusepcbnewfont yes)
      (psnegative no)
      (psa4output no)
      (plotreference yes)
      (plotvalue yes)
      (plotfptext yes)
      (plotinvisibletext no)
      (sketchpadsonfab no)
      (subtractmaskfromsilk no)
      (outputformat 1)
      (mirror no)
      (drillshape 1)
      (scaleselection 1)
      (outputdirectory "gerbers/")
    )
  )
{net_decls}
  (gr_rect (start 0 0) (end {BOARD_W:.1f} {BOARD_H:.1f})
    (stroke (width 0.15) (type solid)) (fill none) (layer "Edge.Cuts") (uuid "{uid('edge_cuts')}")
  )
""" + "\n".join(fps) + "\n" + "\n".join(texts) + "\n" + "\n".join(traces) + "\n" + gnd_zone + "\n)\n"

    PCB_PATH.write_text(content, encoding="utf-8")
    return PCB_PATH


def main() -> int:
    path = generate_pcb()
    print(f"[OK] Generated 2-layer PCB: {path} ({path.stat().st_size:,} B)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
