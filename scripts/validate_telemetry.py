#!/usr/bin/env python3
"""
Validator paket telemetri & ACK JSON + XOR Checksum untuk Smart Scale ESP32 <-> Android.
"""
import argparse
import json
import re
import sys
from typing import Any

HEX_2_RE = re.compile(r"^[0-9A-F]{2}$")


def compute_xor_checksum(payload_without_cs: str) -> str:
    """Hitung XOR checksum 2-digit uppercase hex dari prefix UTF-8."""
    xor_val = 0
    for ch in payload_without_cs.encode("utf-8"):
        xor_val ^= ch
    return f"{xor_val:02X}"


def _is_real_number(val: Any) -> bool:
    return isinstance(val, (int, float)) and not isinstance(val, bool)


def _is_non_neg_int(val: Any) -> bool:
    return isinstance(val, int) and not isinstance(val, bool) and val >= 0


def _verify_xor_and_parse(raw_line: str) -> tuple[bool, dict[str, Any] | None, str]:
    line = raw_line.strip()
    marker = ',"cs":"'
    if marker not in line or not line.endswith('"}'):
        return False, None, "Format frame tidak memiliki field 'cs' di akhir JSON."

    idx = line.rfind(marker)
    payload_prefix = line[:idx]
    expected_cs = compute_xor_checksum(payload_prefix)
    actual_cs = line[idx + len(marker):-2]

    if not HEX_2_RE.fullmatch(actual_cs):
        return False, None, f"Format checksum tidak valid (harus 2-digit uppercase hex): {actual_cs!r}"

    if expected_cs != actual_cs:
        return False, None, f"Checksum mismatch! Expected {expected_cs}, got {actual_cs}"

    try:
        data = json.loads(line)
    except json.JSONDecodeError as exc:
        return False, None, f"JSON tidak valid: {exc}"

    if not isinstance(data, dict):
        return False, None, "Payload JSON harus berupa objek."

    return True, data, ""


def validate_frame(raw_line: str) -> tuple[bool, str]:
    """Validasi satu baris frame telemetri sensor ESP32 -> Android."""
    ok, data, err = _verify_xor_and_parse(raw_line)
    if not ok or data is None:
        return False, err

    required_keys = {"w", "t", "st", "ts", "cs"}
    if not required_keys.issubset(data.keys()):
        return False, f"Field wajib hilang: {sorted(required_keys - set(data.keys()))}"

    if not _is_real_number(data["w"]):
        return False, f"Field 'w' harus numerik: {data['w']!r}"
    if data["t"] is not None and not _is_real_number(data["t"]):
        return False, f"Field 't' harus numerik atau null: {data['t']!r}"
    if not (isinstance(data["st"], int) and not isinstance(data["st"], bool) and data["st"] in (0, 1)):
        return False, f"Field 'st' harus 0 atau 1: {data['st']!r}"
    if not _is_non_neg_int(data["ts"]):
        return False, f"Field 'ts' harus integer >= 0: {data['ts']!r}"

    temp_str = f"{data['t']}°C" if data["t"] is not None else "N/A (null)"
    return True, f"VALID -> Berat: {data['w']}g | Suhu: {temp_str} | Stabil: {bool(data['st'])}"


def validate_ack_frame(raw_line: str) -> tuple[bool, str]:
    """Validasi satu baris paket respons/ACK perintah ESP32 -> Android."""
    ok, data, err = _verify_xor_and_parse(raw_line)
    if not ok or data is None:
        return False, err

    required_keys = {"ack", "ok", "ts", "cs"}
    if not required_keys.issubset(data.keys()):
        return False, f"Field wajib ACK hilang: {sorted(required_keys - set(data.keys()))}"

    if not isinstance(data["ack"], str) or not data["ack"]:
        return False, f"Field 'ack' tidak valid: {data['ack']!r}"
    if not isinstance(data["ok"], bool):
        return False, f"Field 'ok' harus boolean: {data['ok']!r}"
    if not _is_non_neg_int(data["ts"]):
        return False, f"Field 'ts' harus integer >= 0: {data['ts']!r}"

    return True, f"VALID ACK -> {data['ack']} | ok={data['ok']}"


def build_signed_frame(prefix_without_cs: str) -> str:
    """Bangun frame lengkap dengan checksum XOR dan CRLF untuk simulasi/pengujian."""
    cs = compute_xor_checksum(prefix_without_cs)
    return f'{prefix_without_cs},"cs":"{cs}"}}\r\n'


def run_self_tests() -> bool:
    """Jalankan suite regresi protokol telemetri dan ACK."""
    # 1. Sample standar dokumentasi (cs harus 58)
    sample_prefix = '{"w":125.42,"t":92.5,"st":1,"ts":171052300'
    sample_frame = build_signed_frame(sample_prefix)
    print(f"Sample Frame: {sample_frame.strip()}")
    ok, msg = validate_frame(sample_frame)
    print(msg)
    assert ok and '"cs":"58"' in sample_frame, f"Sample frame failed: {msg}"

    # 2. Probe DS18B20 dilepas ("t":null) dan bobot negatif pasca-TARE
    null_probe_frame = build_signed_frame('{"w":-12.35,"t":null,"st":0,"ts":171052350')
    ok, msg = validate_frame(null_probe_frame)
    assert ok, f"Null temp / negative tare frame failed: {msg}"

    # 3. Checksum korup harus ditolak
    bad_cs = sample_frame.replace('"cs":"58"', '"cs":"A4"')
    ok, _ = validate_frame(bad_cs)
    assert not ok, "Corrupted checksum was unexpectedly accepted"

    # 4. Field 'st' invalid (2) atau boolean harus ditolak meski checksum valid
    bad_st = build_signed_frame('{"w":10.0,"t":null,"st":2,"ts":100')
    ok, _ = validate_frame(bad_st)
    assert not ok, "Invalid stability flag st=2 was accepted"

    # 5. Frame ACK valid (v1.0)
    ack_frame = build_signed_frame('{"ack":"SYS_INFO","ok":true,"fw":"1.0.0","cal":true,"part":"ota_0","ts":171052450')
    ok, msg = validate_ack_frame(ack_frame)
    assert ok, f"Valid ACK frame failed: {msg}"

    # 6. Frame ACK v1.2 CAL_STATUS & SYS_INFO (ensure < 512 byte TX_FRAME_BUF_SIZE)
    cal_status_v12 = build_signed_frame(
        '{"ack":"CAL_STATUS","ok":true,"nvs":"OK","cal_flags":7,"cal_cnt":3,'
        '"zero":-123456,"scale":421.3520,"t_ref":28.4,"t_off":-0.35,"k_temp":0.0000,'
        '"cap_g":5000,"res_g":0.020,"lc_type":1,"flt":0,"azt_g":0.080,"dz_g":0.050,'
        '"ovl_pct":105,"mv_v":1.00,"ref_g":500.0,"sps":80.0,"rms_g":0.004,"p2p":18,'
        '"raw":-123450,"hx711":true,"temp_ok":true,"ovl":false,"sat":false,"ts":171052500'
    )
    assert len(cal_status_v12.encode("utf-8")) < 512, f"CAL_STATUS exceeded TX buffer: {len(cal_status_v12)}"
    ok, msg = validate_ack_frame(cal_status_v12)
    assert ok, f"CAL_STATUS v1.2 failed: {msg}"

    sys_info_v12 = build_signed_frame(
        '{"ack":"SYS_INFO","ok":true,"fw":"1.2.0","cal":true,"hx711":true,"temp_ok":true,'
        '"rate_hz":20,"heap_free":184320,"raw":-8388608,"zero":-123456,"scale":421.3520,'
        '"t_off":-0.35,"nvs":"OK","cap_g":5000,"lc_type":1,"flt":0,"sps":80.0,'
        '"rms_g":0.004,"ovl":false,"sat":false,"part":"ota_0","ts":171052600'
    )
    assert len(sys_info_v12.encode("utf-8")) < 512, f"SYS_INFO v1.2 exceeded TX buffer: {len(sys_info_v12)}"
    ok, msg = validate_ack_frame(sys_info_v12)
    assert ok, f"SYS_INFO v1.2 failed: {msg}"

    set_lc_v12 = build_signed_frame(
        '{"ack":"SET_LOADCELL","ok":true,"lc_type":2,"cap_g":50000.0,"res_g":1.000,'
        '"flt":0,"azt_g":2.500,"dz_g":1.500,"k_temp":0.0000,"nvs":"OK","ts":171052700'
    )
    ok, msg = validate_ack_frame(set_lc_v12)
    assert ok, f"SET_LOADCELL v1.2 failed: {msg}"

    # 7. v1.3 Scale-SamHL32D telemetry optional flags, BTN event ACK, STREAM_RATE & SYS_INFO
    telem_flags = build_signed_frame('{"w":5100.00,"t":30.2,"st":0,"ts":171052800,"hx":0,"ovl":1,"sat":1')
    ok, msg = validate_frame(telem_flags)
    assert ok, f"v1.3 telemetry flags frame failed: {msg}"

    for act in ("SHORT", "DOUBLE", "LONG"):
        btn_ack = build_signed_frame(f'{{"ack":"BTN","ok":true,"act":"{act}","ts":171052810')
        ok, msg = validate_ack_frame(btn_ack)
        assert ok, f"BTN {act} ACK failed: {msg}"

    rate_ack = build_signed_frame('{"ack":"STREAM_RATE","ok":true,"rate_hz":10,"ts":171052820')
    ok, msg = validate_ack_frame(rate_ack)
    assert ok, f"STREAM_RATE ACK failed: {msg}"

    sys_info_v13 = build_signed_frame(
        '{"ack":"SYS_INFO","ok":true,"fw":"1.3.0","name":"Scale-SamHL32D","btn":true,'
        '"cal":true,"hx711":true,"temp_ok":true,"rate_hz":20,"heap_free":184320,'
        '"raw":-8388608,"zero":-123456,"scale":421.3520,"t_off":-0.35,"nvs":"OK",'
        '"cap_g":5000,"lc_type":1,"flt":0,"sps":80.0,"rms_g":0.004,"ovl":false,'
        '"sat":false,"part":"ota_0","ts":171052830'
    )
    assert len(sys_info_v13.encode("utf-8")) < 512, f"SYS_INFO v1.3 exceeded TX buffer: {len(sys_info_v13)}"
    ok, msg = validate_ack_frame(sys_info_v13)
    assert ok, f"SYS_INFO v1.3 failed: {msg}"

    print("All telemetry & ACK protocol tests passed.")
    return True


def _validate_stream(lines) -> int:
    failures = 0
    for idx, line in enumerate(lines, start=1):
        if not line.strip():
            continue
        is_ack = '"ack":' in line
        ok, msg = validate_ack_frame(line) if is_ack else validate_frame(line)
        print(f"[{idx}] {msg}")
        if not ok:
            failures += 1
    return 1 if failures else 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="SmartScale Telemetry & ACK Validator")
    parser.add_argument("--stdin", action="store_true", help="Baca stream frame dari stdin")
    parser.add_argument("--file", type=str, help="Baca stream frame dari file log")
    args = parser.parse_args()

    if args.stdin:
        sys.exit(_validate_stream(sys.stdin))
    if args.file:
        with open(args.file, "r", encoding="utf-8") as fh:
            sys.exit(_validate_stream(fh))

    sys.exit(0 if run_self_tests() else 1)
