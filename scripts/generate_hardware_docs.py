#!/usr/bin/env python3
"""
Deterministic Hardware Documentation Generator for ScaleMind AI (Scale-SamHL32D).

Generates:
  1. docs/hardware/scalemind_schematic_pro.svg & .png   (IEEE/IEC A3 CAD Schematic)
  2. docs/hardware/scalemind_wiring_realistic.svg & .png (Top-Down Realistic PCB Wiring)
  3. docs/hardware/scalemind_bom_netlist.csv             (BOM & Pin-to-Pin Netlist)

Single source of truth verified directly against:
  firmware/main/include/board_pins.h
"""

from __future__ import annotations

import csv
import math
import os
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import (
    Arc,
    Circle,
    FancyBboxPatch,
    Polygon,
    Rectangle,
    Wedge,
)
from matplotlib.lines import Line2D
import numpy as np

# ---------------------------------------------------------------------------
# Paths & Pinout Source of Truth
# ---------------------------------------------------------------------------
ROOT_DIR = Path(__file__).resolve().parent.parent
BOARD_PINS_H = ROOT_DIR / "firmware" / "main" / "include" / "board_pins.h"
OUT_DIR = ROOT_DIR / "docs" / "hardware"

EXPECTED_PINS = {
    "PIN_HX711_DOUT": 26,
    "PIN_HX711_SCK": 25,
    "PIN_DS18B20_DQ": 16,
    "PIN_LED_BT_STATUS": 2,
    "PIN_LED_TEMP_PROBE": 15,
    "PIN_BTN_INTERACT": 27,
}


def verify_board_pins_h() -> dict[str, int]:
    """Cross-check hard-coded netlist constants against firmware/main/include/board_pins.h."""
    if not BOARD_PINS_H.exists():
        raise FileNotFoundError(f"Missing firmware pin header: {BOARD_PINS_H}")
    text = BOARD_PINS_H.read_text(encoding="utf-8")
    parsed: dict[str, int] = {}
    for macro, gpio in re.findall(r"#define\s+(PIN_\w+)\s+GPIO_NUM_(\d+)", text):
        parsed[macro] = int(gpio)
    for macro, expected in EXPECTED_PINS.items():
        if parsed.get(macro) != expected:
            raise ValueError(
                f"Pin mismatch for {macro}: board_pins.h has {parsed.get(macro)}, "
                f"expected {expected}"
            )
    return parsed


# ---------------------------------------------------------------------------
# Drawing Primitives (Matplotlib, exact mm coordinates)
# ---------------------------------------------------------------------------
def _wire(ax, pts, color="#0D47A1", lw=1.4, ls="-", z=3):
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    ax.plot(xs, ys, color=color, linewidth=lw, linestyle=ls, solid_capstyle="round",
            solid_joinstyle="round", zorder=z)


def _jdot(ax, x, y, color="#0D47A1", r=0.85, z=5):
    ax.add_patch(Circle((x, y), r, facecolor=color, edgecolor="none", zorder=z))


def _gnd_symbol(ax, x, y, color="#1A2E44", scale=1.0, z=4):
    """Standard IEC/IEEE earth/GND triangle bars."""
    _wire(ax, [(x, y), (x, y - 3.2 * scale)], color=color, lw=1.2, z=z)
    _wire(ax, [(x - 3.2 * scale, y - 3.2 * scale), (x + 3.2 * scale, y - 3.2 * scale)],
          color=color, lw=1.4, z=z)
    _wire(ax, [(x - 2.1 * scale, y - 4.7 * scale), (x + 2.1 * scale, y - 4.7 * scale)],
          color=color, lw=1.2, z=z)
    _wire(ax, [(x - 1.0 * scale, y - 6.1 * scale), (x + 1.0 * scale, y - 6.1 * scale)],
          color=color, lw=1.1, z=z)


def _vcc_symbol(ax, x, y, label="3V3", color="#C62828", scale=1.0, z=4):
    """Standard upward power rail bar symbol."""
    _wire(ax, [(x, y), (x, y + 3.6 * scale)], color=color, lw=1.2, z=z)
    _wire(ax, [(x - 2.8 * scale, y + 3.6 * scale), (x + 2.8 * scale, y + 3.6 * scale)],
          color=color, lw=1.8, z=z)
    ax.text(x, y + 4.8 * scale, label, ha="center", va="bottom",
            fontsize=6.8 * max(0.85, scale), fontweight="bold", color=color,
            family="DejaVu Sans Mono", zorder=z + 1)


def _resistor_v(ax, x, y_top, y_bot, ref="", val="", side="right", color="#1A2E44", z=4):
    """Vertical IEEE zig-zag resistor symbol centered between y_top and y_bot."""
    ym = (y_top + y_bot) / 2.0
    body_h = 12.0
    hw = 1.9
    y1 = ym + body_h / 2.0
    y2 = ym - body_h / 2.0
    _wire(ax, [(x, y_top), (x, y1)], color=color, lw=1.2, z=z)
    zig_ys = np.linspace(y1, y2, 13)
    zig_xs = [x]
    for i in range(1, 12):
        zig_xs.append(x + (hw if i % 2 == 1 else -hw))
    zig_xs.append(x)
    ax.plot(zig_xs, zig_ys, color=color, lw=1.35, solid_joinstyle="miter", zorder=z)
    _wire(ax, [(x, y2), (x, y_bot)], color=color, lw=1.2, z=z)

    dx = 3.2 if side == "right" else -3.2
    ha = "left" if side == "right" else "right"
    if ref:
        ax.text(x + dx, ym + 1.9, ref, ha=ha, va="center", fontsize=6.5,
                fontweight="bold", color="#0F172A", family="DejaVu Sans", zorder=z + 1)
    if val:
        ax.text(x + dx, ym - 1.9, val, ha=ha, va="center", fontsize=6.2,
                color="#334155", family="DejaVu Sans Mono", zorder=z + 1)


def _resistor_h(ax, x_left, x_right, y, ref="", val="", side="top", color="#1A2E44", z=4):
    """Horizontal IEEE zig-zag resistor symbol centered between x_left and x_right."""
    xm = (x_left + x_right) / 2.0
    body_w = 11.5
    hh = 1.85
    x1 = xm - body_w / 2.0
    x2 = xm + body_w / 2.0
    _wire(ax, [(x_left, y), (x1, y)], color=color, lw=1.2, z=z)
    zig_xs = np.linspace(x1, x2, 13)
    zig_ys = [y]
    for i in range(1, 12):
        zig_ys.append(y + (hh if i % 2 == 1 else -hh))
    zig_ys.append(y)
    ax.plot(zig_xs, zig_ys, color=color, lw=1.35, solid_joinstyle="miter", zorder=z)
    _wire(ax, [(x2, y), (x_right, y)], color=color, lw=1.2, z=z)

    dy = 3.2 if side == "top" else -3.2
    va = "bottom" if side == "top" else "top"
    if ref or val:
        txt = f"{ref} {val}".strip()
        ax.text(xm, y + dy, txt, ha="center", va=va, fontsize=6.2,
                fontweight="bold", color="#0F172A", family="DejaVu Sans Mono", zorder=z + 1)


def _cap_v(ax, x, y_top, y_bot, ref="", val="", polarized=False, color="#1A2E44", z=4):
    """Vertical capacitor symbol."""
    ym = (y_top + y_bot) / 2.0
    gap = 1.15
    pw = 3.6
    _wire(ax, [(x, y_top), (x, ym + gap)], color=color, lw=1.2, z=z)
    _wire(ax, [(x - pw, ym + gap), (x + pw, ym + gap)], color=color, lw=1.8, z=z)
    if polarized:
        ax.text(x - 4.4, ym + 2.8, "+", fontsize=7.5, fontweight="bold",
                color=color, ha="center", va="center", zorder=z + 1)
        xs = np.linspace(x - pw, x + pw, 20)
        ys = ym - gap - 0.85 * (1 - ((xs - x) / pw) ** 2)
        ax.plot(xs, ys, color=color, lw=1.6, zorder=z)
    else:
        _wire(ax, [(x - pw, ym - gap), (x + pw, ym - gap)], color=color, lw=1.8, z=z)
    _wire(ax, [(x, ym - gap), (x, y_bot)], color=color, lw=1.2, z=z)

    if ref:
        ax.text(x + 4.8, ym + 1.8, ref, ha="left", va="center", fontsize=6.3,
                fontweight="bold", color="#0F172A", family="DejaVu Sans", zorder=z + 1)
    if val:
        ax.text(x + 4.8, ym - 1.8, val, ha="left", va="center", fontsize=6.0,
                color="#334155", family="DejaVu Sans Mono", zorder=z + 1)


def _led_v(ax, x, y_top, y_bot, ref="", label="", led_color="#1565C0", color="#1A2E44", z=4):
    """Vertical LED pointing downward (Anode top -> Cathode bottom)."""
    ym = (y_top + y_bot) / 2.0
    _wire(ax, [(x, y_top), (x, ym + 3.0)], color=color, lw=1.2, z=z)
    tri = Polygon([(x - 3.0, ym + 3.0), (x + 3.0, ym + 3.0), (x, ym - 3.0)],
                  closed=True, facecolor=led_color, alpha=0.22,
                  edgecolor=color, linewidth=1.35, zorder=z)
    ax.add_patch(tri)
    _wire(ax, [(x - 3.0, ym - 3.0), (x + 3.0, ym - 3.0)], color=color, lw=1.6, z=z)
    _wire(ax, [(x, ym - 3.0), (x, y_bot)], color=color, lw=1.2, z=z)
    # Light emission arrows
    for dy in (1.4, -0.9):
        ax.annotate("", xy=(x + 7.2, ym + dy - 1.8), xytext=(x + 3.6, ym + dy + 0.5),
                    arrowprops=dict(arrowstyle="->", color=led_color, lw=1.0), zorder=z + 1)
    if ref:
        ax.text(x + 8.3, ym + 1.4, ref, ha="left", va="center", fontsize=6.4,
                fontweight="bold", color="#0F172A", zorder=z + 1)
    if label:
        ax.text(x + 8.3, ym - 2.0, label, ha="left", va="center", fontsize=5.9,
                color=led_color, fontweight="bold", family="DejaVu Sans Mono", zorder=z + 1)


def _switch_no_v(ax, x, y_top, y_bot, ref="SW1", label="Tactile 6x6", color="#1A2E44", z=4):
    """Vertical Normally-Open push button switch symbol."""
    ym = (y_top + y_bot) / 2.0
    _wire(ax, [(x, y_top), (x, ym + 4.2)], color=color, lw=1.2, z=z)
    _wire(ax, [(x, ym - 4.2), (x, y_bot)], color=color, lw=1.2, z=z)
    ax.add_patch(Circle((x, ym + 4.2), 1.0, facecolor="white", edgecolor=color, lw=1.2, zorder=z + 1))
    ax.add_patch(Circle((x, ym - 4.2), 1.0, facecolor="white", edgecolor=color, lw=1.2, zorder=z + 1))
    # Bridge bar pushed slightly open to the right
    _wire(ax, [(x + 2.4, ym + 5.0), (x + 2.4, ym - 5.0)], color=color, lw=1.6, z=z)
    _wire(ax, [(x + 2.4, ym), (x + 5.2, ym)], color=color, lw=1.2, z=z)
    _wire(ax, [(x + 5.2, ym + 2.4), (x + 5.2, ym - 2.4)], color=color, lw=1.5, z=z)
    ax.text(x + 6.8, ym + 2.8, ref, ha="left", va="center", fontsize=6.5,
            fontweight="bold", color="#0F172A", zorder=z + 1)
    ax.text(x + 6.8, ym - 2.2, label, ha="left", va="center", fontsize=5.2,
            color="#334155", family="DejaVu Sans", zorder=z + 1)


def _net_label(ax, x, y, text, color="#0D47A1", side="right", z=6):
    dx = 0.0 if side == "center" else (1.0 if side == "right" else -1.0)
    ha = "center" if side == "center" else ("left" if side == "right" else "right")
    ax.text(x + dx, y + 1.15, text, ha=ha, va="bottom", fontsize=5.9,
            fontweight="bold", color=color, family="DejaVu Sans Mono", zorder=z)


# ---------------------------------------------------------------------------
# 1. PROFESSIONAL IEEE/IEC CAD SCHEMATIC (ISO A3 Landscape: 420 x 297 mm)
# ---------------------------------------------------------------------------
def generate_cad_schematic(pins: dict[str, int]) -> tuple[Path, Path]:
    W, H = 420.0, 297.0
    fig = plt.figure(figsize=(16.54, 11.69), dpi=200)
    ax = fig.add_axes([0, 0, 1, 1])
    ax.set_xlim(0, W)
    ax.set_ylim(0, H)
    ax.set_aspect("equal")
    ax.axis("off")
    fig.patch.set_facecolor("#FFFFFF")
    ax.set_facecolor("#FFFFFF")

    # Subtle drafting grid
    for gx in range(10, 415, 5):
        ax.plot([gx, gx], [10, 287], color="#F1F5F9", lw=0.35, zorder=0)
    for gy in range(10, 290, 5):
        ax.plot([10, 410], [gy, gy], color="#F1F5F9", lw=0.35, zorder=0)

    # ISO A3 outer/inner frame + zone markers
    BORDER = "#1E293B"
    ax.add_patch(Rectangle((6, 6), W - 12, H - 12, fill=False, edgecolor=BORDER, lw=1.6, zorder=1))
    ax.add_patch(Rectangle((12, 12), W - 24, H - 24, fill=False, edgecolor=BORDER, lw=0.9, zorder=1))

    cols = "12345678"
    cw = (W - 24) / len(cols)
    for i, c in enumerate(cols):
        xm = 12 + (i + 0.5) * cw
        ax.text(xm, 290.0, c, ha="center", va="center", fontsize=7.0, color="#475569", fontweight="bold")
        ax.text(xm, 9.0, c, ha="center", va="center", fontsize=7.0, color="#475569", fontweight="bold")
        if i > 0:
            xd = 12 + i * cw
            ax.plot([xd, xd], [6, 12], color=BORDER, lw=0.7, zorder=1)
            ax.plot([xd, xd], [H - 12, H - 6], color=BORDER, lw=0.7, zorder=1)

    rows = "ABCDEF"
    rh = (H - 24) / len(rows)
    for i, r in enumerate(rows):
        ym = H - 12 - (i + 0.5) * rh
        ax.text(9.0, ym, r, ha="center", va="center", fontsize=7.0, color="#475569", fontweight="bold")
        ax.text(W - 9.0, ym, r, ha="center", va="center", fontsize=7.0, color="#475569", fontweight="bold")
        if i > 0:
            yd = H - 12 - i * rh
            ax.plot([6, 12], [yd, yd], color=BORDER, lw=0.7, zorder=1)
            ax.plot([W - 12, W - 6], [yd, yd], color=BORDER, lw=0.7, zorder=1)

    # Top sheet banner
    ax.text(18, 278.5, "SCALEMIND AI  —  HARDWARE SCHEMATIC (ESP32-WROOM-32 + HX711 + DS18B20)",
            fontsize=11.0, fontweight="bold", color="#0F172A", family="DejaVu Sans")
    ax.text(18, 272.8, "Reference Design: Scale-SamHL32D  |  Firmware v1.3.0 Dual-Core AMP (80 SPS / 20 Hz Telemetry)  |  Supply Option: 3.3V Regulated Rail (Safe Logic)",
            fontsize=6.9, color="#475569", family="DejaVu Sans")
    ax.plot([16, 404], [269.5, 269.5], color="#CBD5E1", lw=0.8)

    # -----------------------------------------------------------------------
    # BLOCK A: J1 LOAD CELL (Wheatstone Bridge, TAL220 / YZC-131 4-Wire)
    # -----------------------------------------------------------------------
    j1x, j1y, j1w, j1h = 22, 160, 44, 72
    ax.add_patch(Rectangle((j1x, j1y), j1w, j1h, facecolor="#F8FAFC",
                           edgecolor="#0F172A", lw=1.35, zorder=2))
    ax.text(j1x + j1w / 2, j1y + j1h + 3.0, "J1: Load Cell 4-Wire",
            ha="center", va="bottom", fontsize=7.5, fontweight="bold", color="#0F172A")
    ax.text(j1x + j1w / 2, j1y + j1h - 5.2, "TAL220 / YZC-131",
            ha="center", va="center", fontsize=6.0, color="#475569", family="DejaVu Sans Mono")

    # Diamond Wheatstone bridge inside J1
    bx, by, br = j1x + 21, j1y + 34, 13.5
    bridge_pts = [(bx, by + br), (bx + br, by), (bx, by - br), (bx - br, by)]
    ax.add_patch(Polygon(bridge_pts, closed=True, fill=False, edgecolor="#334155", lw=1.1, zorder=3))
    # Strain gauge zig-zag indicators (midpoints)
    for (p1, p2) in zip(bridge_pts, bridge_pts[1:] + bridge_pts[:1]):
        mx, my = (p1[0] + p2[0]) / 2, (p1[1] + p2[1]) / 2
        ax.add_patch(Rectangle((mx - 2.0, my - 2.0), 4.0, 4.0,
                               facecolor="#E2E8F0", edgecolor="#0F172A", lw=0.8, zorder=4))
    ax.text(bx, by + br + 2.8, "E+", ha="center", va="bottom", fontsize=5.6, color="#C62828", fontweight="bold")
    ax.text(bx, by - br - 2.6, "E-", ha="center", va="top", fontsize=5.6, color="#1E293B", fontweight="bold")
    ax.text(bx - br - 1.5, by, "A-", ha="right", va="center", fontsize=5.6, color="#475569", fontweight="bold")
    ax.text(bx + br + 1.5, by, "A+", ha="left", va="center", fontsize=5.6, color="#1B5E20", fontweight="bold")
    ax.text(j1x + j1w / 2, j1y + 6.5, "1 / 5 / 10 kg\n(2.0 mV/V typ.)",
            ha="center", va="center", fontsize=5.6, color="#64748B")

    # -----------------------------------------------------------------------
    # BLOCK B: U2 HX711 GREEN PCB MODULE (Indonesian Market Type)
    # -----------------------------------------------------------------------
    u2x, u2y, u2w, u2h = 98, 152, 62, 86
    ax.add_patch(Rectangle((u2x, u2y), u2w, u2h, facecolor="#F0FDF4",
                           edgecolor="#14532D", lw=1.6, zorder=2))
    # Header bar
    ax.add_patch(Rectangle((u2x, u2y + u2h - 10), u2w, 10, facecolor="#166534",
                           edgecolor="#14532D", lw=1.0, zorder=2))
    ax.text(u2x + u2w / 2, u2y + u2h - 5.0, "U2: HX711 MODULE (GREEN PCB)",
            ha="center", va="center", fontsize=6.6, fontweight="bold", color="#FFFFFF")
    ax.text(u2x + u2w / 2, u2y + u2h + 3.0, "Tipe Pasaran Indonesia (SOP-16)",
            ha="center", va="bottom", fontsize=6.7, color="#166534", fontweight="bold")

    # Left analog pads on U2
    u2_left_pins = [
        ("E+", 218, "#C62828", "RED"),
        ("E-", 206, "#1E293B", "BLK"),
        ("A-", 194, "#64748B", "WHT"),
        ("A+", 182, "#2E7D32", "GRN"),
        ("B-", 170, "#94A3B8", "NC"),
        ("B+", 158, "#94A3B8", "NC"),
    ]
    for label, py, pcol, colcode in u2_left_pins:
        _wire(ax, [(u2x - 5.0, py), (u2x, py)], color="#1E293B", lw=1.1, z=3)
        ax.text(u2x + 2.5, py, label, ha="left", va="center", fontsize=6.6,
                fontweight="bold", color=pcol, family="DejaVu Sans Mono", zorder=4)
        if colcode == "NC":
            ax.text(u2x - 7.0, py, "x NC", ha="right", va="center", fontsize=5.8,
                    color="#94A3B8", fontweight="bold", family="DejaVu Sans Mono")

    # Route J1 -> U2 (clean orthogonal Manhattan lines)
    lc_wires = [
        (218, "#C62828", "E+ (Merah)"),
        (206, "#1E293B", "E- (Hitam)"),
        (194, "#64748B", "A- (Putih)"),
        (182, "#2E7D32", "A+ (Hijau)"),
    ]
    for py, wcol, wlbl in lc_wires:
        _wire(ax, [(j1x + j1w, py), (u2x - 5.0, py)], color=wcol, lw=1.6, z=3)
        ax.text((j1x + j1w + u2x - 5.0) / 2, py + 1.5, wlbl, ha="center", va="bottom",
                fontsize=5.4, fontweight="bold", color=wcol, family="DejaVu Sans")

    # Center internal annotation inside U2
    ax.text(u2x + u2w / 2, 190, "24-Bit ADC\nCh.A Gain=128\n\nPin 15 (RATE)\nMOD -> 80 SPS*",
            ha="center", va="center", fontsize=5.8, color="#14532D", family="DejaVu Sans Mono")

    # Right digital pads on U2
    u2_right_pins = [
        ("VCC", 220, "#C62828"),
        ("DT",  204, "#EF6C00"),
        ("SCK", 188, "#7B1FA2"),
        ("GND", 172, "#1E293B"),
    ]
    for label, py, pcol in u2_right_pins:
        _wire(ax, [(u2x + u2w, py), (u2x + u2w + 5.0, py)], color="#1E293B", lw=1.1, z=3)
        ax.text(u2x + u2w - 2.5, py, label, ha="right", va="center", fontsize=6.6,
                fontweight="bold", color=pcol, family="DejaVu Sans Mono", zorder=4)

    # Power & GND on U2 right side
    _wire(ax, [(u2x + u2w + 5.0, 220), (u2x + u2w + 13.0, 220)], color="#C62828", lw=1.5)
    _vcc_symbol(ax, u2x + u2w + 13.0, 220, "3V3", color="#C62828", scale=0.95)
    _wire(ax, [(u2x + u2w + 5.0, 172), (u2x + u2w + 13.0, 172)], color="#1E293B", lw=1.5)
    _gnd_symbol(ax, u2x + u2w + 13.0, 172, color="#1E293B", scale=0.9)

    # -----------------------------------------------------------------------
    # BLOCK C: U1 ESP32 DEVKIT V1 (ESP-WROOM-32, 30-PIN)
    # -----------------------------------------------------------------------
    u1x, u1y, u1w, u1h = 196, 130, 74, 118
    ax.add_patch(Rectangle((u1x, u1y), u1w, u1h, facecolor="#F8FAFC",
                           edgecolor="#0F172A", lw=1.7, zorder=2))
    ax.add_patch(Rectangle((u1x, u1y + u1h - 11.5), u1w, 11.5, facecolor="#0F172A",
                           edgecolor="#0F172A", lw=1.0, zorder=2))
    ax.text(u1x + u1w / 2, u1y + u1h - 5.8, "U1: ESP32 DEVKIT V1 (30-PIN)",
            ha="center", va="center", fontsize=6.7, fontweight="bold", color="#FFFFFF")
    ax.text(u1x + u1w / 2, u1y + u1h + 3.0, "ESP-WROOM-32  |  4 MB Flash  |  Dual-Core AMP",
            ha="center", va="bottom", fontsize=6.4, color="#334155", fontweight="bold")

    # Core architecture summary inside U1
    ax.add_patch(FancyBboxPatch((u1x + 17, u1y + 34), 40, 48, boxstyle="round,pad=1.5",
                                facecolor="#EFF6FF", edgecolor="#93C5FD", lw=0.9, zorder=3))
    ax.text(u1x + u1w / 2, u1y + 68, "Core 0 (PRO_CPU)", ha="center", va="center",
            fontsize=5.7, fontweight="bold", color="#1E3A8A", zorder=4)
    ax.text(u1x + u1w / 2, u1y + 59, "BT SPP + BLE 20Hz\nDS18B20 RMT\nBTN GPIO 27\nTWDT 750 ms",
            ha="center", va="center", fontsize=5.2, color="#334155", zorder=4)
    ax.plot([u1x + 20, u1x + 54], [u1y + 49, u1y + 49], color="#93C5FD", lw=0.7, zorder=4)
    ax.text(u1x + u1w / 2, u1y + 44, "Core 1 (APP_CPU)", ha="center", va="center",
            fontsize=5.7, fontweight="bold", color="#14532D", zorder=4)
    ax.text(u1x + u1w / 2, u1y + 37.5, "HX711 80 SPS ISR\n+ Median/EMA DSP",
            ha="center", va="center", fontsize=5.2, color="#334155", zorder=4)

    # U1 Left Pins
    u1_left = [
        ("3V3",                    226, "#C62828"),
        (f"GPIO {pins['PIN_HX711_DOUT']} (D26)", 204, "#EF6C00"),
        (f"GPIO {pins['PIN_HX711_SCK']} (D25)",  188, "#7B1FA2"),
        ("VIN (5V USB)",           156, "#B45309"),
        ("GND",                    140, "#1E293B"),
    ]
    for lbl, py, pcol in u1_left:
        _wire(ax, [(u1x - 5.0, py), (u1x, py)], color=pcol, lw=1.2)
        ax.text(u1x + 2.5, py, lbl, ha="left", va="center", fontsize=5.8,
                fontweight="bold", color=pcol, family="DejaVu Sans Mono", zorder=4)

    # Connect U2 <-> U1 (DT & SCK)
    _wire(ax, [(u2x + u2w + 5.0, 204), (u1x - 5.0, 204)], color="#EF6C00", lw=1.65)
    _net_label(ax, (u2x + u2w + u1x) / 2, 204, "HX711_DOUT", color="#EF6C00", side="center")
    _wire(ax, [(u2x + u2w + 5.0, 188), (u1x - 5.0, 188)], color="#7B1FA2", lw=1.65)
    _net_label(ax, (u2x + u2w + u1x) / 2, 188, "HX711_SCK", color="#7B1FA2", side="center")

    # U1 power & GND rails
    _wire(ax, [(u1x - 5.0, 226), (u1x - 11.0, 226)], color="#C62828", lw=1.5)
    _vcc_symbol(ax, u1x - 11.0, 226, "3V3", color="#C62828", scale=0.95)
    _wire(ax, [(u1x - 5.0, 156), (u1x - 11.0, 156)], color="#B45309", lw=1.5)
    _vcc_symbol(ax, u1x - 11.0, 156, "5V_USB", color="#B45309", scale=0.82)
    _wire(ax, [(u1x - 5.0, 140), (u1x - 11.0, 140)], color="#1E293B", lw=1.5)
    _gnd_symbol(ax, u1x - 11.0, 140, color="#1E293B", scale=0.9)

    # U1 Right Pins
    u1_right = [
        (f"GPIO {pins['PIN_DS18B20_DQ']} (RX2)", 224, "#CA8A04"),
        (f"GPIO {pins['PIN_BTN_INTERACT']} (D27)", 196, "#00838F"),
        (f"GPIO {pins['PIN_LED_BT_STATUS']} (D2)", 168, "#1565C0"),
        (f"GPIO {pins['PIN_LED_TEMP_PROBE']} (D15)", 148, "#2E7D32"),
    ]
    for lbl, py, pcol in u1_right:
        _wire(ax, [(u1x + u1w, py), (u1x + u1w + 5.0, py)], color=pcol, lw=1.2)
        ax.text(u1x + u1w - 2.5, py, lbl, ha="right", va="center", fontsize=5.8,
                fontweight="bold", color=pcol, family="DejaVu Sans Mono", zorder=4)

    # -----------------------------------------------------------------------
    # BLOCK D: DS18B20 RMT 1-Wire Probe (Top Right)
    # -----------------------------------------------------------------------
    # Line from GPIO 16 (y=224) to DS18B20 block
    _wire(ax, [(u1x + u1w + 5.0, 224), (326, 224)], color="#CA8A04", lw=1.65)
    _net_label(ax, 293, 224, "1-Wire DQ", color="#A16207", side="center")

    # External pull-up R1 = 4.7k to 3V3
    r1x = 307
    _jdot(ax, r1x, 224, color="#CA8A04")
    _resistor_v(ax, r1x, 248, 224, ref="R1", val="4.7 kΩ", side="right", color="#1A2E44")
    _vcc_symbol(ax, r1x, 248, "3V3", color="#C62828", scale=0.95)

    # DS18B20 box
    dsx, dsy, dsw, dsh = 326, 208, 56, 32
    ax.add_patch(Rectangle((dsx, dsy), dsw, dsh, facecolor="#FEFCE8",
                           edgecolor="#854D0E", lw=1.4, zorder=2))
    ax.text(dsx + dsw / 2, dsy + dsh + 2.6, "J2: DS18B20 Probe",
            ha="center", va="bottom", fontsize=7.0, fontweight="bold", color="#854D0E")
    ax.text(dsx + 2.5, 232, "VDD (Merah)", ha="left", va="center", fontsize=5.6, color="#C62828", fontweight="bold")
    ax.text(dsx + 2.5, 224, "DQ  (Kuning)", ha="left", va="center", fontsize=5.6, color="#A16207", fontweight="bold")
    ax.text(dsx + 2.5, 215, "GND (Hitam)", ha="left", va="center", fontsize=5.6, color="#1E293B", fontweight="bold")
    ax.text(dsx + dsw - 2.5, 224, "Opsional\nRMT\n-55..125°C", ha="right", va="center",
            fontsize=5.3, color="#713F12", family="DejaVu Sans")
    _wire(ax, [(dsx + 36, 232), (dsx + dsw + 6, 232)], color="#C62828", lw=1.4)
    _vcc_symbol(ax, dsx + dsw + 6, 232, "3V3", color="#C62828", scale=0.9)
    _wire(ax, [(dsx + 36, 215), (dsx + dsw + 6, 215)], color="#1E293B", lw=1.4)
    _gnd_symbol(ax, dsx + dsw + 6, 215, color="#1E293B", scale=0.85)

    # -----------------------------------------------------------------------
    # BLOCK E: SW1 Interaction Button (GPIO 27, Active-LOW + Ext Pull-Up 10k)
    # -----------------------------------------------------------------------
    # SW1 line must reach x=352
    _wire(ax, [(u1x + u1w + 5.0, 196), (352, 196)], color="#00838F", lw=1.65)
    _net_label(ax, 293, 196, "BTN_INTERACT", color="#00838F", side="center")

    # External pull-up R4 = 10k to 3V3
    r4x = 310
    _jdot(ax, r4x, 196, color="#00838F")
    _resistor_v(ax, r4x, 216, 196, ref="R4", val="10 kΩ", side="left", color="#1A2E44")
    _vcc_symbol(ax, r4x, 216, "3V3", color="#C62828", scale=0.82)

    # Optional C3 debounce cap 100nF
    c3x = 328
    _jdot(ax, c3x, 196, color="#00838F")
    _cap_v(ax, c3x, 196, 178, ref="C3* (opt)", val="100nF", polarized=False, color="#475569")
    _gnd_symbol(ax, c3x, 178, color="#1E293B", scale=0.72)

    # Tactile Switch SW1
    _switch_no_v(ax, 352, 196, 178, ref="SW1", label="SHORT: PTT\nDBL: TARE\nLONG: PAIR")
    _gnd_symbol(ax, 352, 178, color="#1E293B", scale=0.72)

    # -----------------------------------------------------------------------
    # BLOCK F: STATUS LEDs (GPIO 2 BT + GPIO 15 Temp Probe)
    # -----------------------------------------------------------------------
    # LED 1: GPIO 2 -> R2 330R -> D1 Blue -> GND
    _wire(ax, [(u1x + u1w + 5.0, 168), (288, 168)], color="#1565C0", lw=1.6)
    _resistor_h(ax, 288, 316, 168, ref="R2", val="330 Ω", side="top", color="#1A2E44")
    _wire(ax, [(316, 168), (322, 168)], color="#1565C0", lw=1.4)
    _led_v(ax, 322, 168, 152, ref="D1", label="BT (Blue)*", led_color="#1565C0")
    _gnd_symbol(ax, 322, 152, color="#1E293B", scale=0.7)

    # LED 2: GPIO 15 -> R3 330R -> D2 Green -> GND
    _wire(ax, [(u1x + u1w + 5.0, 148), (288, 148)], color="#2E7D32", lw=1.6)
    _resistor_h(ax, 288, 316, 148, ref="R3", val="330 Ω", side="top", color="#1A2E44")
    _wire(ax, [(316, 148), (358, 148)], color="#2E7D32", lw=1.4)
    _led_v(ax, 358, 148, 132, ref="D2", label="TEMP (Green)**", led_color="#2E7D32")
    _gnd_symbol(ax, 358, 132, color="#1E293B", scale=0.7)

    # -----------------------------------------------------------------------
    # BOTTOM PANELS (Engineering Notes, Power Decoupling, 80 SPS Mod, 5V Option)
    # -----------------------------------------------------------------------
    # Panel 1: Power Rail Decoupling
    p1x, p1y, p1w, p1h = 22, 74, 72, 62
    ax.add_patch(FancyBboxPatch((p1x, p1y), p1w, p1h, boxstyle="round,pad=1.0",
                                facecolor="#F8FAFC", edgecolor="#64748B", lw=1.0, zorder=2))
    ax.text(p1x + 3.0, p1y + p1h - 5.2, "DECOUPLING RAIL 3V3 (NEAR HX711)",
            fontsize=6.2, fontweight="bold", color="#0F172A")
    _wire(ax, [(p1x + 14, p1y + 44), (p1x + 52, p1y + 44)], color="#C62828", lw=1.5)
    _vcc_symbol(ax, p1x + 14, p1y + 44, "3V3", color="#C62828", scale=0.85)
    _wire(ax, [(p1x + 14, p1y + 20), (p1x + 52, p1y + 20)], color="#1E293B", lw=1.5)
    _gnd_symbol(ax, p1x + 14, p1y + 20, color="#1E293B", scale=0.72)
    _jdot(ax, p1x + 26, p1y + 44, color="#C62828")
    _jdot(ax, p1x + 26, p1y + 20, color="#1E293B")
    _cap_v(ax, p1x + 26, p1y + 44, p1y + 20, ref="C1", val="100 nF", polarized=False)
    _jdot(ax, p1x + 48, p1y + 44, color="#C62828")
    _jdot(ax, p1x + 48, p1y + 20, color="#1E293B")
    _cap_v(ax, p1x + 48, p1y + 44, p1y + 20, ref="C2", val="47 µF", polarized=True)
    ax.text(p1x + p1w / 2, p1y + 5.8, "Star-ground ke GND ESP32; kurangi ripple RF BT.",
            ha="center", va="center", fontsize=5.3, color="#475569")

    # Panel 2: HX711 80 SPS Hardware Mod Callout
    p2x, p2y, p2w, p2h = 102, 74, 86, 62
    ax.add_patch(FancyBboxPatch((p2x, p2y), p2w, p2h, boxstyle="round,pad=1.0",
                                facecolor="#F0FDF4", edgecolor="#166534", lw=1.1, zorder=2))
    ax.text(p2x + 3.0, p2y + p2h - 5.2, "*MODIFIKASI WAJIB: HX711 10 -> 80 SPS",
            fontsize=6.2, fontweight="bold", color="#14532D")
    # Mini SOP-16 chip illustration
    cx, cy, cw_ic, ch_ic = p2x + 16, p2y + 20, 22, 26
    ax.add_patch(Rectangle((cx, cy), cw_ic, ch_ic, facecolor="#1E293B", edgecolor="#0F172A", lw=1.0, zorder=3))
    ax.text(cx + cw_ic / 2, cy + ch_ic / 2, "HX711\nSOP-16", ha="center", va="center",
            fontsize=5.2, color="#FFFFFF", fontweight="bold", family="DejaVu Sans Mono", zorder=4)
    ax.add_patch(Circle((cx + 3.2, cy + ch_ic - 3.2), 1.1, facecolor="#E2E8F0", edgecolor="none", zorder=4))
    # Draw pins on right side (9..16)
    for idx in range(8):
        py_ic = cy + 2.5 + idx * 3.0
        pin_num = 9 + idx
        col_p = "#EF6C00" if pin_num == 15 else "#94A3B8"
        ax.add_patch(Rectangle((cx + cw_ic, py_ic - 0.6), 3.6, 1.2, facecolor=col_p, edgecolor="none", zorder=3))
        if pin_num in (15, 16):
            ax.text(cx + cw_ic + 5.0, py_ic, f"P{pin_num} {'RATE' if pin_num==15 else 'DVDD'}",
                    ha="left", va="center", fontsize=5.1, fontweight="bold",
                    color="#C2410C" if pin_num == 15 else "#C62828", family="DejaVu Sans Mono")
    # Cut & Jumper annotation
    ax.annotate("Angkat/potong jalur\nRATE ke GND,\njumper ke DVDD/VCC",
                xy=(cx + cw_ic + 3.6, cy + 2.5 + 6 * 3.0),
                xytext=(p2x + 56, p2y + 26),
                fontsize=5.3, fontweight="bold", color="#14532D",
                arrowprops=dict(arrowstyle="->", color="#C2410C", lw=1.1),
                va="center")
    ax.text(p2x + p2w / 2, p2y + 5.8, "Default modul hijau ID = 10 SPS (GND). Target DSP = 80 SPS.",
            ha="center", va="center", fontsize=5.1, color="#166534")

    # Panel 3: Optional 5V Supply Voltage Divider
    p3x, p3y, p3w, p3h = 196, 74, 86, 62
    ax.add_patch(FancyBboxPatch((p3x, p3y), p3w, p3h, boxstyle="round,pad=1.0",
                                facecolor="#FFFBEB", edgecolor="#B45309", lw=1.0, ls="--", zorder=2))
    ax.text(p3x + 3.0, p3y + p3h - 5.2, "OPSI ALTERNATIF: HX711 SUPLAI 5V (VIN)",
            fontsize=6.0, fontweight="bold", color="#92400E")
    _wire(ax, [(p3x + 10, p3y + 39), (p3x + 26, p3y + 39)], color="#EF6C00", lw=1.3)
    ax.text(p3x + 10, p3y + 41.2, "DT (5V)", fontsize=5.5, color="#C2410C", fontweight="bold", family="DejaVu Sans Mono")
    _resistor_h(ax, p3x + 26, p3x + 50, p3y + 39, ref="R5", val="1 kΩ", side="top", color="#92400E")
    _wire(ax, [(p3x + 50, p3y + 39), (p3x + 76, p3y + 39)], color="#EF6C00", lw=1.3)
    ax.text(p3x + 76, p3y + 41.2, "GPIO 26", ha="right", fontsize=5.5, color="#0F172A", fontweight="bold", family="DejaVu Sans Mono")
    _jdot(ax, p3x + 56, p3y + 39, color="#92400E")
    _resistor_v(ax, p3x + 56, p3y + 39, p3y + 19, ref="R6", val="2 kΩ", side="right", color="#92400E")
    _gnd_symbol(ax, p3x + 56, p3y + 19, color="#1E293B", scale=0.65)
    ax.text(p3x + p3w / 2, p3y + 5.8, "Vout = 5V × 2k/(1k+2k) = 3.33V aman. Tidak perlu di mode 3V3.",
            ha="center", va="center", fontsize=5.0, color="#92400E")

    # Panel 4: Engineering Design Notes
    p4x, p4y, p4w, p4h = 22, 18, 260, 48
    ax.add_patch(Rectangle((p4x, p4y), p4w, p4h, facecolor="#F8FAFC",
                           edgecolor="#94A3B8", lw=0.9, zorder=2))
    ax.text(p4x + 4, p4y + p4h - 5.5, "CATATAN TEKNIS & INVARIAN HARDWARE (SOURCE: board_pins.h / bsp_*.c)",
            fontsize=6.4, fontweight="bold", color="#0F172A")
    notes = [
        "1. GPIO 26 (HX711 DOUT): Input NEGEDGE ISR, weak internal pull-up aktif di firmware untuk mendeteksi kabel putus/floating.",
        "2. GPIO 27 (BTN_INTERACT): Internal pull-up DINONAKTIFKAN (GPIO_PULLUP_DISABLE). Resistor eksternal R4 (10 kΩ ke 3V3) WAJIB dipasang.",
        "3. GPIO 2 (*D1 BT): Terhubung pula ke LED biru onboard ESP32 DevKit V1. GPIO 15 (**D2 TEMP): Strapping pin MTDO — jangan ditarik LOW kuat saat boot.",
        "4. GPIO 16 (RX2 / DS18B20 DQ): Dijalankan via RMT 1-Wire Open-Drain. Wajib resistor eksternal R1 (4.7 kΩ ke 3V3). Probe bersifat opsional.",
        "5. Radio BT: CONFIG_BTDM_CTRL_MODEM_SLEEP dinonaktifkan pada sdkconfig.defaults agar tidak memicu lonjakan arus pada rail analog HX711.",
        "6. Keamanan: Gunakan 3V3 terregulasi ke HX711 untuk logika 3.3V langsung. Jika memakai 5V, wajib pasang voltage divider R5/R6 pada jalur DT.",
    ]
    for i, line in enumerate(notes):
        ax.text(p4x + 4, p4y + p4h - 11.8 - i * 5.7, line,
                fontsize=5.4, color="#334155", family="DejaVu Sans")

    # -----------------------------------------------------------------------
    # ISO TITLE BLOCK (Bottom Right)
    # -----------------------------------------------------------------------
    tx, ty, tw, th = 290, 18, 114, 96
    ax.add_patch(Rectangle((tx, ty), tw, th, facecolor="#FFFFFF",
                           edgecolor="#0F172A", lw=1.4, zorder=2))
    # Horizontal dividers
    for ydiv in (ty + 22, ty + 40, ty + 58, ty + 76):
        ax.plot([tx, tx + tw], [ydiv, ydiv], color="#0F172A", lw=0.8, zorder=3)
    # Vertical dividers
    ax.plot([tx + 57, tx + 57], [ty, ty + 22], color="#0F172A", lw=0.8, zorder=3)
    ax.plot([tx + 38, tx + 38], [ty + 22, ty + 40], color="#0F172A", lw=0.8, zorder=3)
    ax.plot([tx + 76, tx + 76], [ty + 22, ty + 40], color="#0F172A", lw=0.8, zorder=3)

    # Top header strip
    ax.add_patch(Rectangle((tx, ty + 76), tw, 20, facecolor="#0F172A", edgecolor="#0F172A", lw=0.8, zorder=2))
    ax.text(tx + tw / 2, ty + 88.5, "SCALEMIND AI", ha="center", va="center",
            fontsize=11.0, fontweight="bold", color="#FFFFFF", family="DejaVu Sans")
    ax.text(tx + tw / 2, ty + 81.2, "SAMSARA HOMELAB  ·  SMART SCALE HARDWARE", ha="center", va="center",
            fontsize=5.6, color="#93C5FD", family="DejaVu Sans")

    ax.text(tx + 3, ty + 71.5, "JUDUL DOKUMEN:", fontsize=5.0, color="#64748B", fontweight="bold")
    ax.text(tx + 3, ty + 64.0, "ESP32-WROOM-32 + HX711 + DS18B20 Main Schematic", fontsize=6.2,
            color="#0F172A", fontweight="bold")

    ax.text(tx + 3, ty + 53.5, "DEVICE / BT NAME:", fontsize=5.0, color="#64748B", fontweight="bold")
    ax.text(tx + 3, ty + 46.0, "Scale-SamHL32D  (SPP + BLE GATT 20 Hz)", fontsize=6.1,
            color="#0F172A", family="DejaVu Sans Mono", fontweight="bold")

    ax.text(tx + 3, ty + 35.5, "SHEET:", fontsize=4.9, color="#64748B", fontweight="bold")
    ax.text(tx + 19, ty + 28.0, "1 / 1", ha="center", fontsize=7.0, fontweight="bold", color="#0F172A")
    ax.text(tx + 41, ty + 35.5, "SIZE:", fontsize=4.9, color="#64748B", fontweight="bold")
    ax.text(tx + 57, ty + 28.0, "A3", ha="center", fontsize=7.0, fontweight="bold", color="#0F172A")
    ax.text(tx + 79, ty + 35.5, "REV:", fontsize=4.9, color="#64748B", fontweight="bold")
    ax.text(tx + 95, ty + 28.0, "v1.3.0", ha="center", fontsize=7.0, fontweight="bold", color="#166534")

    ax.text(tx + 3, ty + 16.5, "DATE:", fontsize=4.9, color="#64748B", fontweight="bold")
    ax.text(tx + 3, ty + 7.5, "2026-12-22", fontsize=6.5, fontweight="bold", color="#0F172A", family="DejaVu Sans Mono")
    ax.text(tx + 60, ty + 16.5, "SOURCE OF TRUTH:", fontsize=4.9, color="#64748B", fontweight="bold")
    ax.text(tx + 60, ty + 7.5, "board_pins.h (Verified)", fontsize=6.0, fontweight="bold", color="#1565C0", family="DejaVu Sans Mono")

    svg_path = OUT_DIR / "scalemind_schematic_pro.svg"
    png_path = OUT_DIR / "scalemind_schematic_pro.png"
    fig.savefig(svg_path, format="svg", facecolor="#FFFFFF")
    fig.savefig(png_path, format="png", dpi=200, facecolor="#FFFFFF")
    plt.close(fig)
    return svg_path, png_path


# ---------------------------------------------------------------------------
# 2. REALISTIC TOP-DOWN HARDWARE WIRING DIAGRAM (True Pin-to-Pin Pictorial)
# ---------------------------------------------------------------------------
def _draw_axial_resistor(ax, x, y, length, bands, orientation="h", label="", z=10):
    """Draw a realistic tan 1/4W carbon/metal film axial resistor with 4 color bands."""
    body_l = length * 0.52
    body_t = 3.2
    if orientation == "h":
        # Leads
        ax.plot([x - length / 2, x + length / 2], [y, y], color="#94A3B8", lw=1.6, zorder=z - 1)
        ax.add_patch(FancyBboxPatch((x - body_l / 2, y - body_t / 2), body_l, body_t,
                                    boxstyle="round,pad=0.3,rounding_size=1.2",
                                    facecolor="#E3C89B", edgecolor="#8B6D3B", lw=0.8, zorder=z))
        bpos = np.linspace(-body_l * 0.34, body_l * 0.34, len(bands))
        for bx_off, bcol in zip(bpos, bands):
            ax.add_patch(Rectangle((x + bx_off - 0.55, y - body_t / 2 - 0.1), 1.1, body_t + 0.2,
                                   facecolor=bcol, edgecolor="none", zorder=z + 1))
        if label:
            ax.text(x, y + 3.0, label, ha="center", va="bottom", fontsize=5.3,
                    fontweight="bold", color="#0F172A", family="DejaVu Sans Mono", zorder=z + 2)
    else:
        ax.plot([x, x], [y - length / 2, y + length / 2], color="#94A3B8", lw=1.6, zorder=z - 1)
        ax.add_patch(FancyBboxPatch((x - body_t / 2, y - body_l / 2), body_t, body_l,
                                    boxstyle="round,pad=0.3,rounding_size=1.2",
                                    facecolor="#E3C89B", edgecolor="#8B6D3B", lw=0.8, zorder=z))
        bpos = np.linspace(body_l * 0.34, -body_l * 0.34, len(bands))
        for by_off, bcol in zip(bpos, bands):
            ax.add_patch(Rectangle((x - body_t / 2 - 0.1, y + by_off - 0.55), body_t + 0.2, 1.1,
                                   facecolor=bcol, edgecolor="none", zorder=z + 1))
        if label:
            ax.text(x + 3.0, y, label, ha="left", va="center", fontsize=5.3,
                    fontweight="bold", color="#0F172A", family="DejaVu Sans Mono", zorder=z + 2)


def _jumper(ax, pts, color, lw=2.3, z=6):
    """Draw realistic insulated jumper wire with subtle dark border + end solder dots."""
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    # Outer dark sheath shadow for visual separation when crossing
    ax.plot(xs, ys, color="#0F172A", lw=lw + 1.1, solid_capstyle="round",
            solid_joinstyle="round", alpha=0.38, zorder=z - 0.2)
    ax.plot(xs, ys, color=color, lw=lw, solid_capstyle="round",
            solid_joinstyle="round", zorder=z)
    for (px, py) in (pts[0], pts[-1]):
        ax.add_patch(Circle((px, py), 1.35, facecolor=color, edgecolor="#0F172A", lw=0.65, zorder=z + 1))


def generate_realistic_wiring(pins: dict[str, int]) -> tuple[Path, Path]:
    W, H = 360.0, 230.0
    fig = plt.figure(figsize=(15.0, 9.58), dpi=200)
    ax = fig.add_axes([0, 0, 1, 1])
    ax.set_xlim(0, W)
    ax.set_ylim(0, H)
    ax.set_aspect("equal")
    ax.axis("off")
    fig.patch.set_facecolor("#F1F5F9")
    ax.set_facecolor("#F1F5F9")

    # Subtle ESD workbench dot grid
    gxs = np.arange(8, W, 8)
    gys = np.arange(8, H, 8)
    gx_m, gy_m = np.meshgrid(gxs, gys)
    ax.scatter(gx_m.ravel(), gy_m.ravel(), s=0.6, color="#CBD5E1", zorder=0)

    # Top Title Bar
    ax.add_patch(Rectangle((0, H - 17), W, 17, facecolor="#0F172A", zorder=1))
    ax.text(12, H - 8.5, "SCALEMIND AI  —  DIAGRAM WIRING HARDWARE REALISTIS (TOP-DOWN PIN-TO-PIN)",
            ha="left", va="center", fontsize=10.5, fontweight="bold", color="#FFFFFF", family="DejaVu Sans")
    ax.text(W - 12, H - 8.5, "ESP32 DevKit V1 (30-Pin)  ·  HX711 Hijau (Pasaran ID)  ·  TAL220  ·  DS18B20  ·  Rev v1.3.0",
            ha="right", va="center", fontsize=6.6, color="#93C5FD", family="DejaVu Sans Mono")

    # =======================================================================
    # 1. ESP32 DEVKIT V1 (30-PIN) — CENTER
    # =======================================================================
    ex, ey, ew, eh = 148.0, 44.0, 62.0, 128.0
    # Drop shadow
    ax.add_patch(FancyBboxPatch((ex + 2.0, ey - 2.0), ew, eh,
                                boxstyle="round,pad=0.3,rounding_size=3.0",
                                facecolor="#0F172A", alpha=0.18, edgecolor="none", zorder=1))
    # Main dark matte PCB
    ax.add_patch(FancyBboxPatch((ex, ey), ew, eh,
                                boxstyle="round,pad=0.3,rounding_size=3.0",
                                facecolor="#1E242B", edgecolor="#0F172A", lw=1.2, zorder=2))
    # Mounting holes
    for hx, hy in [(ex + 3.2, ey + 3.2), (ex + ew - 3.2, ey + 3.2),
                   (ex + 3.2, ey + eh - 3.2), (ex + ew - 3.2, ey + eh - 3.2)]:
        ax.add_patch(Circle((hx, hy), 1.8, facecolor="#F1F5F9", edgecolor="#D4AF37", lw=0.8, zorder=3))

    # PCB Meander Antenna (top)
    ax.add_patch(Rectangle((ex + 13, ey + eh - 22), 36, 17, facecolor="#14181D",
                           edgecolor="#334155", lw=0.7, zorder=3))
    ant_x = ex + 16
    ant_y = ey + eh - 19
    ax.plot([ant_x, ant_x, ant_x + 6, ant_x + 6, ant_x + 12, ant_x + 12,
             ant_x + 18, ant_x + 18, ant_x + 24, ant_x + 24, ant_x + 30],
            [ant_y, ant_y + 11, ant_y + 11, ant_y + 3, ant_y + 3, ant_y + 11,
             ant_y + 11, ant_y + 3, ant_y + 3, ant_y + 11, ant_y + 11],
            color="#C9A227", lw=1.4, zorder=4)

    # ESP-WROOM-32 Metal RF Shield
    ax.add_patch(FancyBboxPatch((ex + 13, ey + 64), 36, 40,
                                boxstyle="round,pad=0.2,rounding_size=1.2",
                                facecolor="#CBD5E1", edgecolor="#64748B", lw=1.1, zorder=4))
    ax.text(ex + ew / 2, ey + 90, "ESP-WROOM-32", ha="center", va="center",
            fontsize=5.8, fontweight="bold", color="#334155", family="DejaVu Sans Mono", zorder=5)
    ax.text(ex + ew / 2, ey + 82, "Wi-Fi + BT/BLE", ha="center", va="center",
            fontsize=4.6, color="#475569", family="DejaVu Sans", zorder=5)
    ax.text(ex + ew / 2, ey + 75, "4 MB FLASH", ha="center", va="center",
            fontsize=4.3, color="#64748B", family="DejaVu Sans Mono", zorder=5)

    # Support chips & EN/BOOT buttons
    ax.add_patch(Rectangle((ex + 19, ey + 40), 9, 9, facecolor="#111827", edgecolor="#475569", lw=0.6, zorder=4))
    ax.text(ex + 23.5, ey + 44.5, "CP2102", ha="center", va="center", fontsize=3.4, color="#94A3B8", zorder=5)
    ax.add_patch(Rectangle((ex + 33, ey + 41), 10, 8, facecolor="#111827", edgecolor="#475569", lw=0.6, zorder=4))
    ax.text(ex + 38, ey + 45, "AMS\n1117", ha="center", va="center", fontsize=3.3, color="#94A3B8", zorder=5)

    # EN & BOOT micro tactile buttons
    for bx, blbl in [(ex + 16, "EN"), (ex + 39, "BOOT")]:
        ax.add_patch(Rectangle((bx, ey + 14), 7, 5, facecolor="#D1D5DB", edgecolor="#4B5563", lw=0.6, zorder=4))
        ax.add_patch(Circle((bx + 3.5, ey + 16.5), 1.4, facecolor="#111827", zorder=5))
        ax.text(bx + 3.5, ey + 21.5, blbl, ha="center", va="center", fontsize=4.0, color="#E2E8F0", zorder=5)

    # Micro USB Port
    ax.add_patch(Rectangle((ex + 22, ey - 3.5), 18, 12, facecolor="#94A3B8",
                           edgecolor="#334155", lw=0.9, zorder=4))
    ax.text(ex + 31, ey + 2.5, "USB", ha="center", va="center", fontsize=4.2,
            fontweight="bold", color="#1E293B", zorder=5)

    # Board LEDs (PWR red, D2 blue onboard)
    ax.add_patch(Rectangle((ex + 20, ey + 28), 3.0, 2.0, facecolor="#EF4444", zorder=5))
    ax.text(ex + 21.5, ey + 31.8, "PWR", ha="center", fontsize=3.3, color="#FCA5A5", zorder=5)
    ax.add_patch(Rectangle((ex + 39, ey + 28), 3.0, 2.0, facecolor="#3B82F6", zorder=5))
    ax.text(ex + 40.5, ey + 31.8, "D2", ha="center", fontsize=3.3, color="#93C5FD", zorder=5)

    # Exact 30-pin silkscreen (DOIT ESP32 DevKit V1)
    left_pins = ["EN", "VP", "VN", "D34", "D35", "D32", "D33", "D25", "D26", "D27", "D14", "D12", "D13", "GND", "VIN"]
    right_pins = ["D23", "D22", "TX0", "RX0", "D21", "D19", "D18", "D5", "TX2", "RX2", "D4", "D2", "D15", "GND", "3V3"]
    pin_pos_L: dict[str, tuple[float, float]] = {}
    pin_pos_R: dict[str, tuple[float, float]] = {}
    py_start = ey + eh - 14.0
    py_step = 7.15
    used_L = {"D25", "D26", "D27", "GND"}
    used_R = {"RX2", "D2", "D15", "GND", "3V3"}

    for i, lbl in enumerate(left_pins):
        py = py_start - i * py_step
        px = ex + 3.8
        pin_pos_L[lbl] = (px, py)
        ring = "#F59E0B" if lbl in used_L else "#D4AF37"
        ax.add_patch(Circle((px, py), 1.95 if lbl in used_L else 1.5,
                            facecolor="#E5E7EB", edgecolor=ring, lw=1.1 if lbl in used_L else 0.7, zorder=4))
        ax.add_patch(Circle((px, py), 0.75, facecolor="#111827", zorder=5))
        ax.text(px + 2.8, py, lbl, ha="left", va="center",
                fontsize=4.6 if lbl in used_L else 4.1,
                fontweight="bold" if lbl in used_L else "normal",
                color="#FDE047" if lbl in used_L else "#CBD5E1",
                family="DejaVu Sans Mono", zorder=5)

    for i, lbl in enumerate(right_pins):
        py = py_start - i * py_step
        px = ex + ew - 3.8
        pin_pos_R[lbl] = (px, py)
        ring = "#F59E0B" if lbl in used_R else "#D4AF37"
        ax.add_patch(Circle((px, py), 1.95 if lbl in used_R else 1.5,
                            facecolor="#E5E7EB", edgecolor=ring, lw=1.1 if lbl in used_R else 0.7, zorder=4))
        ax.add_patch(Circle((px, py), 0.75, facecolor="#111827", zorder=5))
        disp = "RX2(16)" if lbl == "RX2" else lbl
        ax.text(px - 2.8, py, disp, ha="right", va="center",
                fontsize=4.2 if lbl == "RX2" else (4.6 if lbl in used_R else 4.1),
                fontweight="bold" if lbl in used_R else "normal",
                color="#FDE047" if lbl in used_R else "#CBD5E1",
                family="DejaVu Sans Mono", zorder=5)

    ax.text(ex + ew / 2, ey - 8.5, "ESP32 DevKit V1 (30-Pin)", ha="center", va="top",
            fontsize=7.0, fontweight="bold", color="#0F172A")

    # =======================================================================
    # 2. HX711 GREEN PCB MODULE (Indonesian Market Type) — TOP LEFT
    # =======================================================================
    hx, hy, hw, hh = 46.0, 126.0, 62.0, 44.0
    ax.add_patch(FancyBboxPatch((hx + 1.8, hy - 1.8), hw, hh,
                                boxstyle="round,pad=0.3,rounding_size=2.0",
                                facecolor="#0F172A", alpha=0.16, edgecolor="none", zorder=1))
    # Authentic green solder mask
    ax.add_patch(FancyBboxPatch((hx, hy), hw, hh,
                                boxstyle="round,pad=0.3,rounding_size=2.0",
                                facecolor="#1B6E3A", edgecolor="#0F4724", lw=1.2, zorder=2))
    # White silkscreen border
    ax.add_patch(Rectangle((hx + 2.2, hy + 2.2), hw - 4.4, hh - 4.4,
                           fill=False, edgecolor="#DCFCE7", lw=0.6, alpha=0.75, zorder=3))
    ax.text(hx + hw / 2, hy + hh + 3.0, "Modul HX711 Hijau (Pasaran Indonesia)",
            ha="center", va="bottom", fontsize=7.0, fontweight="bold", color="#14532D")

    # SOP-16 HX711 IC in center
    icx, icy, icw, ich = hx + 24, hy + 14, 15, 17
    ax.add_patch(Rectangle((icx, icy), icw, ich, facecolor="#111827", edgecolor="#4B5563", lw=0.7, zorder=4))
    ax.add_patch(Circle((icx + 2.4, icy + ich - 2.4), 0.9, facecolor="#D1D5DB", zorder=5))
    ax.text(icx + icw / 2, icy + ich / 2, "HX711", ha="center", va="center",
            fontsize=4.2, color="#E5E7EB", fontweight="bold", rotation=90, family="DejaVu Sans Mono", zorder=5)
    # 8 leads per side; highlight Pin 15 (RATE)
    for k in range(8):
        ly = icy + 1.5 + k * 2.0
        # Left pins (1..8)
        ax.add_patch(Rectangle((icx - 2.2, ly - 0.35), 2.2, 0.7, facecolor="#CBD5E1", zorder=3))
        # Right pins (16 top .. 9 bottom)
        is_rate = (k == 6)  # Pin 15
        pcol = "#F97316" if is_rate else "#CBD5E1"
        ax.add_patch(Rectangle((icx + icw, ly - 0.35), 2.2, 0.7, facecolor=pcol, zorder=4))
    # Callout ring on Pin 15 RATE
    rate_py = icy + 1.5 + 6 * 2.0
    ax.add_patch(Circle((icx + icw + 1.2, rate_py), 2.4, fill=False, edgecolor="#FDE047", lw=1.2, zorder=6))
    ax.annotate("MOD 80 SPS!\nAngkat Pin 15 (RATE)\njumper ke VCC",
                xy=(icx + icw + 3.0, rate_py),
                xytext=(hx + hw / 2 + 4, hy + hh + 12.0),
                fontsize=5.0, fontweight="bold", color="#9A3412", ha="center",
                bbox=dict(boxstyle="round,pad=0.35", facecolor="#FFF7ED", edgecolor="#EA580C", lw=0.9),
                arrowprops=dict(arrowstyle="->", color="#EA580C", lw=1.1), zorder=12)

    # Small SMD parts decorations
    for (sx, sy, scol) in [(hx + 16, hy + 34, "#D97706"), (hx + 22, hy + 34, "#D97706"),
                           (hx + 34, hy + 34, "#1E293B"), (hx + 40, hy + 34, "#D97706"),
                           (hx + 16, hy + 7, "#1E293B"), (hx + 30, hy + 7, "#D97706")]:
        ax.add_patch(Rectangle((sx, sy), 3.6, 2.0, facecolor=scol, edgecolor="#E5E7EB", lw=0.3, zorder=3))

    # Left 6-pad header (E+, E-, A-, A+, B-, B+)
    hx_L_labels = ["E+", "E-", "A-", "A+", "B-", "B+"]
    hx_pos_L: dict[str, tuple[float, float]] = {}
    for i, lbl in enumerate(hx_L_labels):
        py = hy + hh - 6.8 - i * 6.0
        px = hx + 4.2
        hx_pos_L[lbl] = (px, py)
        ax.add_patch(Circle((px, py), 1.85, facecolor="#E5E7EB", edgecolor="#94A3B8", lw=0.8, zorder=4))
        ax.add_patch(Circle((px, py), 0.75, facecolor="#14532D", zorder=5))
        ax.text(px + 3.0, py, lbl, ha="left", va="center", fontsize=5.0,
                fontweight="bold", color="#FFFFFF", family="DejaVu Sans Mono", zorder=5)

    # Right 4-pad header (GND, DT, SCK, VCC)
    hx_R_labels = ["VCC", "SCK", "DT", "GND"]
    hx_pos_R: dict[str, tuple[float, float]] = {}
    for i, lbl in enumerate(hx_R_labels):
        py = hy + hh - 10.5 - i * 7.6
        px = hx + hw - 4.2
        hx_pos_R[lbl] = (px, py)
        ax.add_patch(Circle((px, py), 1.85, facecolor="#E5E7EB", edgecolor="#FDE047", lw=0.9, zorder=4))
        ax.add_patch(Circle((px, py), 0.75, facecolor="#14532D", zorder=5))
        ax.text(px - 3.0, py, lbl, ha="right", va="center", fontsize=5.0,
                fontweight="bold", color="#FFFFFF", family="DejaVu Sans Mono", zorder=5)

    # =======================================================================
    # 3. ALUMINUM BAR LOAD CELL (TAL220 / YZC-131, 5 kg) — BOTTOM LEFT
    # =======================================================================
    lx, ly, lw_b, lh_b = 18.0, 44.0, 88.0, 22.0
    ax.add_patch(FancyBboxPatch((lx + 1.8, ly - 1.8), lw_b, lh_b,
                                boxstyle="round,pad=0.2,rounding_size=1.2",
                                facecolor="#0F172A", alpha=0.14, edgecolor="none", zorder=1))
    # Brushed aluminum beam
    ax.add_patch(FancyBboxPatch((lx, ly), lw_b, lh_b,
                                boxstyle="round,pad=0.2,rounding_size=1.2",
                                facecolor="#D1D5DB", edgecolor="#64748B", lw=1.1, zorder=2))
    # Inner metallic sheen band
    ax.add_patch(Rectangle((lx + 1, ly + lh_b * 0.65), lw_b - 2, lh_b * 0.25,
                           facecolor="#E5E7EB", edgecolor="none", alpha=0.7, zorder=2.5))
    # Mounting holes (left 2x M5, right 2x M4)
    for mx, my, mr in [(lx + 8, ly + 11, 2.8), (lx + 20, ly + 11, 2.8),
                       (lx + lw_b - 20, ly + 11, 2.3), (lx + lw_b - 8, ly + 11, 2.3)]:
        ax.add_patch(Circle((mx, my), mr, facecolor="#F1F5F9", edgecolor="#475569", lw=0.9, zorder=4))
    # Center strain gauge white RTV silicone patch
    ax.add_patch(FancyBboxPatch((lx + 34, ly + 4.5), 20, 13,
                                boxstyle="round,pad=0.2,rounding_size=1.5",
                                facecolor="#F8FAFC", edgecolor="#94A3B8", lw=0.8, zorder=4))
    ax.text(lx + 44, ly + 11, "5 kg\n↓ LOAD", ha="center", va="center",
            fontsize=5.2, fontweight="bold", color="#334155", zorder=5)
    ax.text(lx + lw_b / 2, ly - 5.2, "Load Cell Bar TAL220 / YZC-131 (4-Kabel)",
            ha="center", va="top", fontsize=6.7, fontweight="bold", color="#0F172A")

    # Route Load Cell 4 wires (Merah/Hitam/Putih/Hijau) -> HX711 Left Pads
    lc_route = [
        ("E+", "#DC2626", ly + 16.5, 22.0, "Merah"),
        ("E-", "#1E293B", ly + 13.0, 27.0, "Hitam"),
        ("A-", "#E2E8F0", ly + 9.5,  32.0, "Putih"),
        ("A+", "#16A34A", ly + 6.0,  37.0, "Hijau"),
    ]
    for pad, wcol, y_src, x_bus, cname in lc_route:
        px_dst, py_dst = hx_pos_L[pad]
        # Clean right-to-left loop from load cell right end to HX711 left pads
        pts = [(lx + lw_b, y_src), (lx + lw_b + 6 + (x_bus - 22) * 0.4, y_src),
               (lx + lw_b + 6 + (x_bus - 22) * 0.4, 96.0 + (x_bus - 22) * 0.45),
               (x_bus, 96.0 + (x_bus - 22) * 0.45),
               (x_bus, py_dst), (px_dst, py_dst)]
        _jumper(ax, pts, color=wcol, lw=2.3, z=6)
        ax.text(x_bus, py_dst, f"{pad} {cname}", ha="center", va="center",
                fontsize=4.2, fontweight="bold",
                color="#475569" if wcol == "#E2E8F0" else wcol, family="DejaVu Sans",
                bbox=dict(boxstyle="round,pad=0.14", facecolor="#FFFFFF", edgecolor="#CBD5E1", lw=0.45), zorder=11)

    # =======================================================================
    # 4. DS18B20 WATERPROOF PROBE — TOP RIGHT
    # =======================================================================
    px_d, py_d = 266.0, 166.0
    # Stainless steel probe barrel
    ax.add_patch(FancyBboxPatch((px_d + 22, py_d - 4.0), 48, 8.0,
                                boxstyle="round,pad=0.2,rounding_size=3.6",
                                facecolor="#CBD5E1", edgecolor="#475569", lw=1.0, zorder=3))
    ax.add_patch(Rectangle((px_d + 10, py_d - 3.6), 14, 7.2,
                           facecolor="#1E293B", edgecolor="#0F172A", lw=0.8, zorder=4))
    ax.text(px_d + 46, py_d, "DS18B20 SS", ha="center", va="center",
            fontsize=5.2, fontweight="bold", color="#334155", family="DejaVu Sans Mono", zorder=5)
    ax.text(px_d + 44, py_d + 8.5, "Probe Suhu DS18B20 Waterproof (Opsional)",
            ha="center", va="bottom", fontsize=6.4, fontweight="bold", color="#854D0E",
            bbox=dict(boxstyle="round,pad=0.22", facecolor="#FEFCE8", edgecolor="#CA8A04", lw=0.6), zorder=11)

    ds_vdd = (px_d + 10, py_d + 2.3)
    ds_dq  = (px_d + 10, py_d)
    ds_gnd = (px_d + 10, py_d - 2.3)

    # =======================================================================
    # 5. TACTILE PUSH BUTTON SW1 (6x6 mm) — MID RIGHT
    # =======================================================================
    swx, swy = 290.0, 108.0
    ax.add_patch(FancyBboxPatch((swx - 8, swy - 8), 16, 16,
                                boxstyle="round,pad=0.2,rounding_size=1.2",
                                facecolor="#CBD5E1", edgecolor="#475569", lw=1.1, zorder=3))
    ax.add_patch(Circle((swx, swy), 4.6, facecolor="#1E293B", edgecolor="#0F172A", lw=0.9, zorder=4))
    ax.add_patch(Circle((swx - 1.2, swy + 1.2), 1.4, facecolor="#475569", alpha=0.5, zorder=5))
    # 4 legs
    sw_l1 = (swx - 10, swy + 5.0)
    sw_r1 = (swx + 10, swy + 5.0)
    sw_l2 = (swx - 10, swy - 5.0)
    sw_r2 = (swx + 10, swy - 5.0)
    for lx_p, ly_p in (sw_l1, sw_r1, sw_l2, sw_r2):
        ax.add_patch(Rectangle((lx_p - 1.2, ly_p - 0.9), 2.4, 1.8, facecolor="#94A3B8", edgecolor="#334155", lw=0.5, zorder=3))
    ax.text(swx, swy - 11.8, "SW1: Tactile 6x6 mm\n(SHORT=PTT, DBL=TARE, LONG=PAIR)",
            ha="center", va="top", fontsize=5.3, fontweight="bold", color="#0F172A")

    # =======================================================================
    # 6. EXTERNAL STATUS LEDs (D1 Blue BT + D2 Green Temp) — BOTTOM RIGHT
    # =======================================================================
    def _draw_led_5mm(cx, cy, body_color, edge_color, label):
        ax.add_patch(Circle((cx, cy), 5.6, facecolor=body_color, alpha=0.82, edgecolor=edge_color, lw=1.1, zorder=4))
        ax.add_patch(Circle((cx - 1.6, cy + 1.8), 1.8, facecolor="#FFFFFF", alpha=0.55, zorder=5))
        # Flat cathode rim marker on right side
        ax.plot([cx + 5.0, cx + 5.0], [cy - 3.0, cy + 3.0], color=edge_color, lw=1.8, zorder=5)
        ax.text(cx, cy + 7.4, label, ha="center", va="bottom", fontsize=5.2,
                fontweight="bold", color=edge_color,
                bbox=dict(boxstyle="round,pad=0.15", facecolor="#F1F5F9", edgecolor="none"), zorder=11)
        return (cx - 4.0, cy - 5.2), (cx + 4.0, cy - 5.2)  # (Anode, Cathode)

    d1_a, d1_k = _draw_led_5mm(274.0, 56.0, "#3B82F6", "#1D4ED8", "D1: LED BT\n(Biru 5 mm)")
    d2_a, d2_k = _draw_led_5mm(314.0, 56.0, "#22C55E", "#15803D", "D2: LED Temp\n(Hijau 5 mm)")

    # =======================================================================
    # 7. POWER DISTRIBUTION BUS (3V3 RED & GND BLACK along bottom)
    # =======================================================================
    bus_3v3_y = 26.0
    bus_gnd_y = 18.0
    _jumper(ax, [(134, bus_3v3_y), (348, bus_3v3_y)], color="#DC2626", lw=2.6, z=5)
    _jumper(ax, [(134, bus_gnd_y), (348, bus_gnd_y)], color="#1E293B", lw=2.6, z=5)
    ax.text(124, bus_3v3_y, "BUS 3V3", ha="right", va="center", fontsize=5.5, fontweight="bold", color="#DC2626", family="DejaVu Sans Mono",
            bbox=dict(boxstyle="round,pad=0.15", facecolor="#F1F5F9", edgecolor="none"), zorder=11)
    ax.text(124, bus_gnd_y, "BUS GND", ha="right", va="center", fontsize=5.5, fontweight="bold", color="#1E293B", family="DejaVu Sans Mono",
            bbox=dict(boxstyle="round,pad=0.15", facecolor="#F1F5F9", edgecolor="none"), zorder=11)

    # ESP32 3V3 & GND to Bus
    _jumper(ax, [pin_pos_R["3V3"], (228, pin_pos_R["3V3"][1]), (228, bus_3v3_y)], color="#DC2626", lw=2.3)
    _jumper(ax, [pin_pos_R["GND"], (234, pin_pos_R["GND"][1]), (234, bus_gnd_y)], color="#1E293B", lw=2.3)

    # Decoupling caps C1 (100nF) & C2 (47uF) on power bus
    ax.add_patch(FancyBboxPatch((158, 20.0), 5.0, 4.0, boxstyle="round,pad=0.2,rounding_size=0.8",
                                facecolor="#F59E0B", edgecolor="#92400E", lw=0.7, zorder=8))
    ax.text(160.5, 29.0, "C1 100nF", ha="center", va="bottom", fontsize=4.5, fontweight="bold", color="#78350F")
    ax.plot([160.5, 160.5], [bus_gnd_y, bus_3v3_y], color="#94A3B8", lw=1.0, zorder=4)

    ax.add_patch(Circle((176.5, 22.0), 3.6, facecolor="#1E293B", edgecolor="#64748B", lw=0.9, zorder=8))
    ax.add_patch(Wedge((176.5, 22.0), 3.6, -60, 60, facecolor="#94A3B8", zorder=9))
    ax.text(176.5, 29.0, "C2 47µF", ha="center", va="bottom", fontsize=4.5, fontweight="bold", color="#0F172A")
    ax.plot([176.5, 176.5], [bus_gnd_y, bus_3v3_y], color="#94A3B8", lw=1.0, zorder=4)

    # =======================================================================
    # 8. SIGNAL JUMPER WIRES (100% Exact Pin-to-Pin)
    # =======================================================================
    # HX711 -> ESP32 (VCC=3V3, GND, DT=D26, SCK=D25)
    _jumper(ax, [hx_pos_R["VCC"], (136, hx_pos_R["VCC"][1]), (136, bus_3v3_y)], color="#DC2626", lw=2.2)
    _jumper(ax, [hx_pos_R["GND"], (128, hx_pos_R["GND"][1]), (128, bus_gnd_y)], color="#1E293B", lw=2.2)
    _jumper(ax, [hx_pos_R["DT"], (122, hx_pos_R["DT"][1]), (122, pin_pos_L["D26"][1]), pin_pos_L["D26"]],
            color="#EA580C", lw=2.4)
    _jumper(ax, [hx_pos_R["SCK"], (116, hx_pos_R["SCK"][1]), (116, pin_pos_L["D25"][1]), pin_pos_L["D25"]],
            color="#7E22CE", lw=2.4)

    ax.text(133, 114.5, "DT → D26", fontsize=4.9, fontweight="bold", color="#EA580C", family="DejaVu Sans Mono",
            bbox=dict(boxstyle="round,pad=0.2", facecolor="#FFFFFF", edgecolor="#EA580C", lw=0.6), zorder=11)
    ax.text(133, 121.8, "SCK → D25", fontsize=4.9, fontweight="bold", color="#7E22CE", family="DejaVu Sans Mono",
            bbox=dict(boxstyle="round,pad=0.2", facecolor="#FFFFFF", edgecolor="#7E22CE", lw=0.6), zorder=11)

    # DS18B20 -> ESP32 RX2 (GPIO 16) + R1 4.7k pull-up to 3V3
    _jumper(ax, [ds_vdd, (254, ds_vdd[1]), (254, 192), (344, 192), (344, bus_3v3_y)], color="#DC2626", lw=2.1)
    _jumper(ax, [ds_gnd, (248, ds_gnd[1]), (248, 186), (336, 186), (336, bus_gnd_y)], color="#1E293B", lw=2.1)
    _jumper(ax, [ds_dq, (242, ds_dq[1]), (242, pin_pos_R["RX2"][1]), pin_pos_R["RX2"]], color="#CA8A04", lw=2.4)
    # R1 4.7 kΩ (Yellow, Violet, Red, Gold) between DQ and 3V3 bus
    _draw_axial_resistor(ax, 254, 152, 22, ["#EAB308", "#7C3AED", "#DC2626", "#CA8A04"],
                         orientation="v", label="R1\n4.7kΩ", z=10)
    _jumper(ax, [(254, 163), (242, 163)], color="#CA8A04", lw=1.6, z=7)  # tap DQ
    _jumper(ax, [(254, 141), (254, 134), (344, 134)], color="#DC2626", lw=1.4, z=5)  # tap 3V3

    # SW1 (GPIO 27) + R4 10 kΩ pull-up to 3V3 (routed cleanly below ESP32 PCB, zero overlap!)
    _jumper(ax, [pin_pos_L["D27"], (140, pin_pos_L["D27"][1]), (140, 32.5), (258, 32.5),
                 (258, sw_l1[1]), sw_l1], color="#0891B2", lw=2.4)
    ax.text(224, 32.5, "BTN → D27 (Active-LOW)", fontsize=4.8, fontweight="bold",
            color="#0E7490", family="DejaVu Sans Mono", ha="center", va="center",
            bbox=dict(boxstyle="round,pad=0.18", facecolor="#FFFFFF", edgecolor="#0891B2", lw=0.6), zorder=11)
    # SW1 bottom pin -> GND bus
    _jumper(ax, [sw_r2, (336, sw_r2[1])], color="#1E293B", lw=2.1)
    # R4 10 kΩ (Brown, Black, Orange, Gold) from BTN node to 3V3
    _draw_axial_resistor(ax, 274, 122, 22, ["#78350F", "#111827", "#F97316", "#CA8A04"],
                         orientation="v", label="R4\n10kΩ", z=10)
    _jumper(ax, [(274, 111), (274, sw_l1[1])], color="#0891B2", lw=1.5, z=7)
    _jumper(ax, [(274, 133), (274, 134)], color="#DC2626", lw=1.5, z=7)

    # LEDs D1 (GPIO 2) & D2 (GPIO 15) + R2 / R3 330 Ω (Orange, Orange, Brown, Gold)
    _jumper(ax, [pin_pos_R["D2"], (246, pin_pos_R["D2"][1]), (246, 56.0), (256, 56.0)],
            color="#1D4ED8", lw=2.2)
    _draw_axial_resistor(ax, 263, 56.0, 14, ["#F97316", "#F97316", "#78350F", "#CA8A04"],
                         orientation="h", label="R2 330Ω", z=10)
    _jumper(ax, [(270, 56.0), d1_a], color="#1D4ED8", lw=2.0)
    _jumper(ax, [d1_k, (278, bus_gnd_y)], color="#1E293B", lw=2.0)

    _jumper(ax, [pin_pos_R["D15"], (251, pin_pos_R["D15"][1]), (251, 38.0), (296, 38.0)],
            color="#15803D", lw=2.2)
    _draw_axial_resistor(ax, 303, 38.0, 14, ["#F97316", "#F97316", "#78350F", "#CA8A04"],
                         orientation="h", label="R3 330Ω", z=10)
    _jumper(ax, [(310, 38.0), d2_a], color="#15803D", lw=2.0)
    _jumper(ax, [d2_k, (318, bus_gnd_y)], color="#1E293B", lw=2.0)

    # =======================================================================
    # 9. LEGEND & COLOR CODE BOX (BOTTOM LEFT)
    # =======================================================================
    lgx, lgy, lgw, lgh = 18.0, 11.0, 96.0, 22.0
    ax.add_patch(FancyBboxPatch((lgx, lgy), lgw, lgh, boxstyle="round,pad=0.3,rounding_size=1.5",
                                facecolor="#FFFFFF", edgecolor="#94A3B8", lw=0.8, zorder=3))
    ax.text(lgx + 3.0, lgy + lgh - 4.0, "KODE WARNA JALUR KABEL (100% AKURAT)",
            fontsize=5.2, fontweight="bold", color="#0F172A", zorder=4)
    legend_items = [
        ("#DC2626", "3V3 / E+"),
        ("#1E293B", "GND / E-"),
        ("#EA580C", "HX711 DT (D26)"),
        ("#7E22CE", "HX711 SCK (D25)"),
        ("#CA8A04", "DS18B20 DQ (RX2/16)"),
        ("#0891B2", "BTN (D27)"),
        ("#1D4ED8", "LED BT (D2)"),
        ("#15803D", "LED Temp (D15) / A+"),
    ]
    for i, (lcol, ltxt) in enumerate(legend_items):
        col_i = i // 4
        row_i = i % 4
        lx_i = lgx + 3.5 + col_i * 47.0
        ly_i = lgy + 13.0 - row_i * 3.4
        ax.plot([lx_i, lx_i + 6.5], [ly_i, ly_i], color=lcol, lw=2.2, solid_capstyle="round", zorder=4)
        ax.text(lx_i + 8.5, ly_i, ltxt, ha="left", va="center", fontsize=4.7,
                color="#334155", family="DejaVu Sans Mono", zorder=4)

    svg_path = OUT_DIR / "scalemind_wiring_realistic.svg"
    png_path = OUT_DIR / "scalemind_wiring_realistic.png"
    fig.savefig(svg_path, format="svg", facecolor="#F1F5F9")
    fig.savefig(png_path, format="png", dpi=200, facecolor="#F1F5F9")
    plt.close(fig)
    return svg_path, png_path


# ---------------------------------------------------------------------------
# 3. BOM & NETLIST CSV EXPORT
# ---------------------------------------------------------------------------
def export_bom_netlist(pins: dict[str, int]) -> Path:
    csv_path = OUT_DIR / "scalemind_bom_netlist.csv"
    rows = [
        ("BOM", "U1", "ESP32 DevKit V1 (ESP-WROOM-32, 30-Pin, 4 MB Flash)", "1", "MCU Dual-Core AMP, BT Classic SPP + BLE GATT", "board_pins.h"),
        ("BOM", "U2", "Modul HX711 PCB Hijau (Pasaran Indonesia, SOP-16)", "1", "Mod Pin 15 (RATE) ke VCC untuk 80 SPS", "bsp_hx711.c"),
        ("BOM", "J1", "Load Cell Bar TAL220 / YZC-131 (4-Kabel, 1/5/10 kg)", "1", "Merah=E+, Hitam=E-, Putih=A-, Hijau=A+", "metrology_engine.c"),
        ("BOM", "J2", "Probe Suhu DS18B20 Waterproof Stainless (Opsional)", "1", "Merah=VDD, Hitam=GND, Kuning=DQ (RMT 1-Wire)", "bsp_ds18b20_rmt.c"),
        ("BOM", "SW1", "Tactile Push Button 6x6 mm (NO, Active-LOW)", "1", "SHORT=PTT, DOUBLE=TARE, LONG=PAIR", "bsp_button.c"),
        ("BOM", "D1", "LED 5 mm Biru", "1", "Indikator Status Bluetooth", "app_main.c"),
        ("BOM", "D2", "LED 5 mm Hijau", "1", "Indikator Probe DS18B20", "app_main.c"),
        ("BOM", "R1", "Resistor 4.7 kΩ 1/4W 1%", "1", "External Pull-Up DS18B20 DQ -> 3V3", "bsp_ds18b20_rmt.c"),
        ("BOM", "R2, R3", "Resistor 330 Ω 1/4W 1%", "2", "Current Limiting LED D1 & D2", "app_main.c"),
        ("BOM", "R4", "Resistor 10 kΩ 1/4W 1%", "1", "WAJIB: External Pull-Up BTN GPIO 27 -> 3V3", "bsp_button.c"),
        ("BOM", "R5, R6", "Resistor 1 kΩ & 2 kΩ 1/4W (Opsional)", "2", "Voltage Divider DT hanya jika HX711 disuplai 5V", "SAFETY_NOTE"),
        ("BOM", "C1", "Kapasitor Keramik 100 nF (104)", "1", "Decoupling rail 3V3 dekat HX711", "ANALOG_RAIL"),
        ("BOM", "C2", "Kapasitor Elektrolit 47 µF / 16 V", "1", "Filter ripple RF BT pada rail 3V3", "sdkconfig.defaults"),
        ("BOM", "C3", "Kapasitor Keramik 100 nF (Opsional)", "1", "Hardware debounce paralel SW1", "bsp_button.c"),
        ("NET", "HX711_DOUT", f"ESP32 GPIO {pins['PIN_HX711_DOUT']} (D26)", "U2 HX711 DT", "Input NEGEDGE ISR, weak internal pull-up ON", "board_pins.h"),
        ("NET", "HX711_SCK", f"ESP32 GPIO {pins['PIN_HX711_SCK']} (D25)", "U2 HX711 SCK", "Output Push-Pull", "board_pins.h"),
        ("NET", "DS18B20_DQ", f"ESP32 GPIO {pins['PIN_DS18B20_DQ']} (RX2)", "J2 DS18B20 Kuning + R1 4.7kΩ->3V3", "RMT 1-Wire Open-Drain", "board_pins.h"),
        ("NET", "LED_BT_STATUS", f"ESP32 GPIO {pins['PIN_LED_BT_STATUS']} (D2)", "R2 330Ω -> D1 Anoda -> GND", "Active-HIGH (+ onboard LED DevKit V1)", "board_pins.h"),
        ("NET", "LED_TEMP_PROBE", f"ESP32 GPIO {pins['PIN_LED_TEMP_PROBE']} (D15)", "R3 330Ω -> D2 Anoda -> GND", "Active-HIGH (Strapping pin MTDO)", "board_pins.h"),
        ("NET", "BTN_INTERACT", f"ESP32 GPIO {pins['PIN_BTN_INTERACT']} (D27)", "SW1->GND + R4 10kΩ->3V3 (+ C3 opt)", "Active-LOW, internal pull-up DISABLED", "board_pins.h"),
        ("NET", "LC_EXCIT_POS", "U2 HX711 E+", "J1 Load Cell Merah", "Excitation (+)", "STANDARD_4WIRE"),
        ("NET", "LC_EXCIT_NEG", "U2 HX711 E-", "J1 Load Cell Hitam", "Excitation (-)", "STANDARD_4WIRE"),
        ("NET", "LC_SIG_NEG", "U2 HX711 A-", "J1 Load Cell Putih", "Channel A Signal (-)", "STANDARD_4WIRE"),
        ("NET", "LC_SIG_POS", "U2 HX711 A+", "J1 Load Cell Hijau", "Channel A Signal (+)", "STANDARD_4WIRE"),
    ]
    with csv_path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["Category", "Designator_or_Net", "Component_or_From", "Qty_or_To", "Notes", "Source"])
        writer.writerows(rows)
    return csv_path


def validate_svg(svg_path: Path) -> None:
    ET.parse(svg_path)


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    pins = verify_board_pins_h()
    print(f"[OK] Verified board_pins.h: {pins}")

    sch_svg, sch_png = generate_cad_schematic(pins)
    validate_svg(sch_svg)
    print(f"[OK] Generated CAD Schematic: {sch_svg.name} ({sch_svg.stat().st_size:,} B), {sch_png.name} ({sch_png.stat().st_size:,} B)")

    wir_svg, wir_png = generate_realistic_wiring(pins)
    validate_svg(wir_svg)
    print(f"[OK] Generated Realistic Wiring: {wir_svg.name} ({wir_svg.stat().st_size:,} B), {wir_png.name} ({wir_png.stat().st_size:,} B)")

    csv_path = export_bom_netlist(pins)
    print(f"[OK] Generated BOM/Netlist CSV: {csv_path.name} ({csv_path.stat().st_size:,} B)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
