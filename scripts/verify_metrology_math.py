#!/usr/bin/env python3
"""
Simulasi dan verifikasi regresi rumus analitik & DSP (:core:analytics, :feature:*, firmware).
"""
import math
from typing import Sequence


def classify_bmi_who(bmi: float) -> str:
    """Klasifikasi BMI standar WHO."""
    if bmi < 18.5:
        return "Underweight"
    if bmi < 25.0:
        return "Normal"
    if bmi < 30.0:
        return "Overweight"
    return "Obese"


def calculate_health_metrics(
    weight_kg: float,
    height_cm: float,
    age: int,
    is_male: bool,
    activity_factor: float,
    goal_delta_kcal: float = 0.0,
) -> dict:
    """Kalkulasi BMI WHO, BMR Mifflin-St Jeor, TDEE, dan kuota makro (30/45/25)."""
    height_m = height_cm / 100.0
    bmi = round(weight_kg / (height_m ** 2), 2)
    bmr = (10 * weight_kg) + (6.25 * height_cm) - (5 * age) + (5 if is_male else -161)
    tdee = round(bmr * activity_factor, 1)
    target_kcal = round(tdee + goal_delta_kcal, 1)
    protein_g = round((target_kcal * 0.30) / 4.0, 1)
    carbs_g = round((target_kcal * 0.45) / 4.0, 1)
    fat_g = round((target_kcal * 0.25) / 9.0, 1)
    return {
        "bmi": bmi,
        "bmi_category": classify_bmi_who(bmi),
        "bmr": round(bmr, 1),
        "tdee": tdee,
        "target_kcal": target_kcal,
        "macros_g": {"protein": protein_g, "carbs": carbs_g, "fat": fat_g},
    }


def calculate_cog(w_front_g: float, w_rear_g: float, wheelbase_mm: float) -> float:
    """Hitung titik Center of Gravity (mm dari poros depan)."""
    total = w_front_g + w_rear_g
    if total <= 0:
        return 0.0
    return round((w_rear_g * wheelbase_mm) / total, 2)


def savitzky_golay_5pt_derivative(samples: Sequence[float], dt: float = 0.05) -> float:
    """Turunan pertama Savitzky-Golay 5-titik (dm/dt dalam g/s pada 20 Hz)."""
    if len(samples) != 5 or dt <= 0:
        raise ValueError("Butuh tepat 5 sampel dan dt > 0.")
    y_m2, y_m1, _, y_p1, y_p2 = samples
    return round((-2.0 * y_m2 - y_m1 + y_p1 + 2.0 * y_p2) / (10.0 * dt), 4)


def detect_barista_phase(total_mass_g: float, flow_rate_gs: float, had_bloom_pause: bool) -> str:
    """State helper sederhana untuk fase seduh (FR-BAR-03)."""
    if total_mass_g <= 0.5 and flow_rate_gs < 0.2:
        return "IDLE"
    if 30.0 <= total_mass_g <= 50.0 and flow_rate_gs < 0.2:
        return "BLOOM_PAUSE"
    if not had_bloom_pause and total_mass_g <= 50.0:
        return "BLOOMING"
    if flow_rate_gs >= 0.2:
        return "MAIN_POUR"
    return "DRAWDOWN"


def scale_bakers_math(actual_flour_g: float, percentages: dict[str, float]) -> dict[str, float]:
    """Skala ulang target bahan berdasar massa tepung aktual sebagai 100% (FR-CUL-01)."""
    if actual_flour_g <= 0:
        return {k: 0.0 for k in percentages}
    return {k: round(actual_flour_g * (pct / 100.0), 2) for k, pct in percentages.items()}


def update_recursive_unit_weight(
    prev_unit_g: float,
    prev_count: int,
    new_batch_mass_g: float,
    batch_count: int,
    is_stable: bool,
) -> tuple[float, int]:
    """Penyempurnaan berat satuan rekursif hanya saat beban stabil st == 1 (FR-IND-01)."""
    if not is_stable or batch_count <= 0 or new_batch_mass_g <= 0:
        return prev_unit_g, prev_count
    total_count = prev_count + batch_count
    total_mass = (prev_unit_g * prev_count) + new_batch_mass_g
    return round(total_mass / total_count, 4), total_count


def refine_cumulative_apw(
    prev_unit_g: float,
    prev_count: int,
    pan_anchor_mass_g: float,
    current_net_mass_g: float,
    added_batch_count: int,
    is_stable: bool,
) -> tuple[float, int, float]:
    """Penyempurnaan APW bebas double-counting untuk penambahan kumulatif di atas piringan."""
    if not is_stable or added_batch_count <= 0:
        return prev_unit_g, prev_count, pan_anchor_mass_g
    delta_mass = current_net_mass_g - pan_anchor_mass_g
    if delta_mass <= 0.03:
        return prev_unit_g, prev_count, pan_anchor_mass_g
    new_count = prev_count + added_batch_count
    total_mass = (prev_unit_g * prev_count) + delta_mass
    return round(total_mass / new_count, 6), new_count, current_net_mass_g


def checkweigh_zone(measured: float, target: float, tol_pct: float, is_empty: bool = False) -> str:
    """Klasifikasi Hi/OK/Lo Checkweigher berbasis toleransi persentase."""
    if is_empty:
        return "EMPTY"
    half = target * (tol_pct / 100.0)
    if measured < target - half:
        return "LO"
    if measured > target + half:
        return "HI"
    return "OK"


def linear_regression_leak_rate(points_sec_g: Sequence[tuple[float, float]]) -> dict[str, float]:
    """Regresi linier OLS untuk laju kehilangan massa (g/jam dan mg/menit) (FR-IND-04)."""
    n = len(points_sec_g)
    if n < 2:
        return {"g_per_hour": 0.0, "mg_per_min": 0.0}
    mean_t = sum(p[0] for p in points_sec_g) / n
    mean_w = sum(p[1] for p in points_sec_g) / n
    denom = sum((p[0] - mean_t) ** 2 for p in points_sec_g)
    if denom == 0:
        return {"g_per_hour": 0.0, "mg_per_min": 0.0}
    slope_gs = sum((p[0] - mean_t) * (p[1] - mean_w) for p in points_sec_g) / denom
    loss_gs = -slope_gs
    return {
        "g_per_hour": round(loss_gs * 3600.0, 4),
        "mg_per_min": round(loss_gs * 1000.0 * 60.0, 4),
    }


def resin_part_b_target(part_a_actual_g: float, ratio_a: float, ratio_b: float) -> float:
    """Target massa Part B berdasarkan rasio stoikiometri Part A:B (FR-MAK-01)."""
    if part_a_actual_g <= 0 or ratio_a <= 0 or ratio_b <= 0:
        return 0.0
    return round(part_a_actual_g * (ratio_b / ratio_a), 2)


def is_thermal_runaway(temp_c: float | None, dt_dt_c_per_min: float = 0.0, threshold_c: float = 60.0) -> bool:
    """Deteksi runaway eksotermik saat DS18B20 tersedia (FR-MAK-02)."""
    if temp_c is None:
        return False
    return temp_c > threshold_c or dt_dt_c_per_min >= 10.0


def liquid_density(net_mass_g: float, volume_cm3: float) -> float:
    """Estimasi massa jenis cairan g/cm3 (FR-MAK-04)."""
    if net_mass_g <= 0 or volume_cm3 <= 0:
        return 0.0
    return round(net_mass_g / volume_cm3, 4)


def compensate_thermal_drift(w_filtered: float, t_current: float | None, t_cal: float, k_temp: float) -> float:
    """Kompensasi pergeseran termal firmware (ARCHITECTURE.md 2.3)."""
    if t_current is None:
        return w_filtered
    return round(w_filtered - k_temp * (t_current - t_cal), 4)


def compensate_creep(w_temp: float, elapsed_s: float, c_creep: float, tau_s: float) -> float:
    """Kompensasi rayapan mekanis logaritmik firmware (ARCHITECTURE.md 2.3)."""
    if elapsed_s <= 0 or tau_s <= 0:
        return w_temp
    return round(w_temp - c_creep * math.log(1.0 + (elapsed_s / tau_s)), 4)


def run_regression_suite() -> None:
    """Verifikasi seluruh rumus domain dengan assertions deterministik."""
    h_male = calculate_health_metrics(70.0, 175.0, 28, True, 1.55, -400)
    print("Health Test:", h_male)
    assert h_male["bmi"] == 22.86 and h_male["bmi_category"] == "Normal"
    assert h_male["bmr"] == 1658.8 and h_male["tdee"] == 2571.1 and h_male["target_kcal"] == 2171.1
    assert h_male["macros_g"] == {"protein": 162.8, "carbs": 244.2, "fat": 60.3}

    h_female = calculate_health_metrics(60.0, 165.0, 30, False, 1.375, 0.0)
    assert h_female["bmr"] == 1320.2  # 600 + 1031.25 - 150 - 161 = 1320.25 -> 1320.2

    cog = calculate_cog(420.0, 380.0, 300.0)
    print("CoG Test (mm dari poros depan):", cog)
    assert cog == 142.5
    assert calculate_cog(0.0, 0.0, 300.0) == 0.0

    # Savitzky-Golay: steady vs linear pour 4.0 g/s at 20 Hz (0.2 g per 50 ms step)
    assert savitzky_golay_5pt_derivative([100.0, 100.0, 100.0, 100.0, 100.0]) == 0.0
    assert savitzky_golay_5pt_derivative([10.0, 10.2, 10.4, 10.6, 10.8]) == 4.0

    assert detect_barista_phase(40.0, 0.1, False) == "BLOOM_PAUSE"
    assert detect_barista_phase(120.0, 5.2, True) == "MAIN_POUR"

    scaled = scale_bakers_math(520.0, {"water": 65.0, "yeast": 1.5, "salt": 2.0})
    assert scaled == {"water": 338.0, "yeast": 7.8, "salt": 10.4}
    assert scale_bakers_math(0.0, {"water": 65.0}) == {"water": 0.0}

    unit_w, cnt = update_recursive_unit_weight(0.50, 10, 5.10, 10, is_stable=True)
    assert unit_w == 0.505 and cnt == 20
    assert update_recursive_unit_weight(0.50, 10, 5.10, 10, is_stable=False) == (0.50, 10)

    # Cumulative pan refinement: 10 pcs @ 12.50g -> add 10 pcs on pan (total 25.20g) -> 1.26 g/pc
    apw, total_n, anchor = refine_cumulative_apw(1.25, 10, 12.50, 25.20, 10, is_stable=True)
    assert apw == 1.26 and total_n == 20 and anchor == 25.20
    assert checkweigh_zone(97.5, 100.0, 2.0) == "LO"
    assert checkweigh_zone(100.5, 100.0, 2.0) == "OK"
    assert checkweigh_zone(102.5, 100.0, 2.0) == "HI"

    # Leak 1.8 g/hour = 0.0005 g/s -> over 3600s mass drops 1.8g
    leak = linear_regression_leak_rate([(0.0, 100.0), (1800.0, 99.1), (3600.0, 98.2)])
    assert leak == {"g_per_hour": 1.8, "mg_per_min": 30.0}

    assert resin_part_b_target(100.0, 100.0, 45.0) == 45.0
    assert is_thermal_runaway(None) is False
    assert is_thermal_runaway(61.5) is True
    assert liquid_density(99.8, 100.0) == 0.998

    assert compensate_thermal_drift(100.5, 35.0, 25.0, 0.05) == 100.0
    assert compensate_thermal_drift(100.5, None, 25.0, 0.05) == 100.5
    assert compensate_creep(100.1, 0.0, 0.1, 60.0) == 100.1

    # v1.2 idle-drift regression proof:
    # Old default k_temp=0.02 + +8C ambient rise injected exact -0.16g phantom error at empty pan
    old_idle_phantom = compensate_thermal_drift(0.0, 33.0, 25.0, 0.02)
    assert old_idle_phantom == -0.16, f"Expected -0.16 phantom drift, got {old_idle_phantom}"
    # New default k_temp=0.0 produces exact 0.0g regardless of temperature rise
    new_idle_zero = compensate_thermal_drift(0.0, 33.0, 25.0, 0.0)
    assert new_idle_zero == 0.0, f"Expected 0.0 with k_temp=0.0, got {new_idle_zero}"

    # Simulate AZT + zero deadband holding slow 0.06g empty-pan drift at 0.00g while detecting 0.50g drop
    azt_band = 0.08
    deadband = 0.05
    azt_off = 0.0
    dt = 0.0125  # 80 SPS
    azt_rate = 0.0096  # 0.08 * 0.12 g/s
    for _ in range(1600):  # 20 s of slow 0.06g idle drift
        pre_net = 0.06 - azt_off
        if abs(pre_net) <= azt_band:
            step = max(-azt_rate * dt, min(azt_rate * dt, pre_net))
            azt_off += step
    idle_out = 0.0 if abs(0.06 - azt_off) <= deadband else (0.06 - azt_off)
    assert idle_out == 0.0, f"AZT+deadband failed to suppress 0.06g idle drift: {idle_out}"
    real_drop = 0.50 - azt_off
    assert real_drop > 0.40, f"AZT swallowed real small load: {real_drop}"

    # Regression for real COM53 hardware (11.2 SPS, raw noise sigma=0.053g, +0.12g/min drift, TARE on trough)
    import random
    def sim_real_hw(alpha_slow, azt_band, deadband, azt_rate, blind_s):
        rng = random.Random(42)
        dt_hw = 1.0 / 11.2
        ema1 = ema2 = 0.0
        tare = -0.10
        azt = 0.0
        blind_left = blind_s
        max_idle = 0.0
        for i in range(int(90 / dt_hw)):
            t = i * dt_hw
            raw = 0.002 * t + rng.gauss(0.0, 0.053)
            alpha = alpha_slow if abs(raw - ema2) < 0.25 else 0.45
            ema1 = alpha * raw + (1.0 - alpha) * ema1
            ema2 = alpha * ema1 + (1.0 - alpha) * ema2
            pre = ema2 - tare - azt
            if blind_left > 0.0:
                blind_left -= dt_hw
            elif abs(pre) <= azt_band:
                azt += max(-azt_rate * dt_hw, min(azt_rate * dt_hw, pre))
            net = ema2 - tare - azt
            if abs(net) <= deadband and blind_left <= 0.0:
                net = 0.0
            if t > 3.0:
                max_idle = max(max_idle, abs(net))
        return max_idle

    assert sim_real_hw(0.08, 0.08, 0.05, 0.0096, 1.5) > 0.20, "Old config should escape AZT"
    assert sim_real_hw(0.045, 0.21, 0.13, 0.042, 0.0) == 0.0, "New noise-aware AZT failed to hold 0.00g"

    print("All metrology & domain math assertions passed.")


if __name__ == "__main__":
    run_regression_suite()
