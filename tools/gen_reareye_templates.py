#!/usr/bin/env python3
"""
生成 REAREye 原生 MAML 2.0 背屏模板包：
  1. app/assets/reareye/hyper_agent_pet.zip   （多彩动态像素小螃蟹 Agent 卡片）
  2. app/assets/reareye/hyper_agent_quota.zip （多彩流体能量舱 AI 额度卡片）

纯 Python 标准库（zlib/struct/zipfile/xml）实现，零外部依赖。
"""

from __future__ import annotations

import math
import os
import struct
import xml.etree.ElementTree as ET
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "app" / "assets" / "reareye"

SKINS: dict[str, tuple[tuple[int, int, int], tuple[int, int, int], tuple[int, int, int], tuple[int, int, int]]] = {
    # (body_top, body_bottom, belly, claw)
    "coral": ((255, 107, 87), (225, 29, 72), (253, 186, 116), (251, 113, 133)),
    "emerald": ((52, 211, 153), (5, 150, 105), (167, 243, 208), (45, 212, 191)),
    "aurora": ((56, 189, 248), (139, 92, 246), (196, 181, 253), (96, 165, 250)),
}

MOODS = ("working", "idle", "approval", "stopped", "completed", "quota_low")

BG_THEMES: dict[str, tuple[tuple[int, int, int], tuple[int, int, int]]] = {
    "working": ((52, 211, 153), (56, 189, 248)),
    "idle": ((96, 165, 250), (129, 140, 248)),
    "approval": ((251, 191, 36), (249, 115, 22)),
    "stopped": ((248, 113, 113), (251, 113, 133)),
    "completed": ((16, 185, 129), (52, 211, 153)),
    "quota_low": ((251, 113, 133), (245, 158, 11)),
}


def encode_png(width: int, height: int, rgba: bytearray) -> bytes:
    """将 RGBA 字节缓冲编码为标准 PNG（无外部依赖）。"""
    stride = width * 4
    raw = bytearray((stride + 1) * height)
    for y in range(height):
        src_off = y * stride
        dst_off = y * (stride + 1)
        raw[dst_off] = 0
        raw[dst_off + 1 : dst_off + 1 + stride] = rgba[src_off : src_off + stride]

    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw), level=6)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def blend_pixel(buf: bytearray, w: int, h: int, x: int, y: int, r: int, g: int, b: int, a: int) -> None:
    if x < 0 or y < 0 or x >= w or y >= h or a <= 0:
        return
    idx = (y * w + x) * 4
    if a >= 255:
        buf[idx] = r
        buf[idx + 1] = g
        buf[idx + 2] = b
        buf[idx + 3] = 255
        return
    sa = a / 255.0
    da = buf[idx + 3] / 255.0
    out_a = sa + da * (1.0 - sa)
    if out_a <= 1e-6:
        return
    buf[idx] = int((r * sa + buf[idx] * da * (1.0 - sa)) / out_a)
    buf[idx + 1] = int((g * sa + buf[idx + 1] * da * (1.0 - sa)) / out_a)
    buf[idx + 2] = int((b * sa + buf[idx + 2] * da * (1.0 - sa)) / out_a)
    buf[idx + 3] = int(min(255, round(out_a * 255)))


def fill_rect(
    buf: bytearray,
    w: int,
    h: int,
    x0: float,
    y0: float,
    rw: float,
    rh: float,
    color: tuple[int, int, int],
    alpha: int = 255,
) -> None:
    ix0 = max(0, int(round(x0)))
    iy0 = max(0, int(round(y0)))
    ix1 = min(w, int(round(x0 + rw)))
    iy1 = min(h, int(round(y0 + rh)))
    r, g, b = color
    for y in range(iy0, iy1):
        for x in range(ix0, ix1):
            blend_pixel(buf, w, h, x, y, r, g, b, alpha)


def fill_grad_rect(
    buf: bytearray,
    w: int,
    h: int,
    x0: float,
    y0: float,
    rw: float,
    rh: float,
    c1: tuple[int, int, int],
    c2: tuple[int, int, int],
) -> None:
    ix0 = max(0, int(round(x0)))
    iy0 = max(0, int(round(y0)))
    ix1 = min(w, int(round(x0 + rw)))
    iy1 = min(h, int(round(y0 + rh)))
    span = max(1, iy1 - iy0)
    for y in range(iy0, iy1):
        t = (y - iy0) / span
        r = int(c1[0] + (c2[0] - c1[0]) * t)
        g = int(c1[1] + (c2[1] - c1[1]) * t)
        b = int(c1[2] + (c2[2] - c1[2]) * t)
        for x in range(ix0, ix1):
            blend_pixel(buf, w, h, x, y, r, g, b, 255)


def draw_line_thick(
    buf: bytearray,
    w: int,
    h: int,
    x0: float,
    y0: float,
    x1: float,
    y1: float,
    thickness: float,
    color: tuple[int, int, int],
) -> None:
    steps = max(2, int(math.hypot(x1 - x0, y1 - y0) * 2))
    rad = thickness * 0.5
    r, g, b = color
    for i in range(steps + 1):
        t = i / steps
        px = x0 + (x1 - x0) * t
        py = y0 + (y1 - y0) * t
        for yy in range(max(0, int(py - rad - 1)), min(h, int(py + rad + 2))):
            for xx in range(max(0, int(px - rad - 1)), min(w, int(px + rad + 2))):
                if (xx - px) ** 2 + (yy - py) ** 2 <= rad * rad:
                    blend_pixel(buf, w, h, xx, yy, r, g, b, 255)


def render_crab_png(size: int, skin: str, mood: str, frame: int) -> bytes:
    """绘制像素小螃蟹精灵图（透明底），frame=0/1 实现钳子、脚与道具动态切换。"""
    buf = bytearray(size * size * 4)
    body1, body2, belly, claw = SKINS[skin]
    accent1, accent2 = BG_THEMES[mood]
    unit = size / 18.0
    cx = size * 0.5
    cy = size * 0.54 + (unit * 0.25 if frame == 1 and mood in ("working", "idle") else 0.0)
    if mood in ("approval", "completed") and frame == 1:
        cy -= unit * 0.7

    def gx(v: float) -> float:
        return cx + v * unit

    def gy(v: float) -> float:
        return cy + v * unit

    # 脚部（帧间交替摆动）
    leg_off = 0.45 if (frame == 1 and mood in ("working", "completed")) else -0.25 if mood in ("working", "completed") else 0.0
    fill_rect(buf, size, size, gx(-4.5), gy(2.2 + leg_off), 1.2 * unit, 1.8 * unit, body2)
    fill_rect(buf, size, size, gx(-2.5), gy(2.4 - leg_off), 1.2 * unit, 1.8 * unit, body2)
    fill_rect(buf, size, size, gx(1.3), gy(2.4 + leg_off), 1.2 * unit, 1.8 * unit, body2)
    fill_rect(buf, size, size, gx(3.3), gy(2.2 - leg_off), 1.2 * unit, 1.8 * unit, body2)

    # 蟹壳渐变主体 + 顶部凸起 + 肚皮高光
    fill_grad_rect(buf, size, size, gx(-4.5), gy(-2.5), 9.0 * unit, 4.8 * unit, body1, body2)
    fill_rect(buf, size, size, gx(-3.5), gy(-3.5), 7.0 * unit, 1.2 * unit, body1)
    fill_rect(buf, size, size, gx(-2.5), gy(0.3), 5.0 * unit, 1.6 * unit, belly)

    # 钳子（按情绪和帧号摆动）
    left_y, right_y = -2.2, -2.2
    if mood == "working":
        left_y = -2.3 if frame == 0 else -1.1
        right_y = -1.1 if frame == 0 else -2.3
    elif mood in ("approval", "completed"):
        left_y = -4.2 if frame == 0 else -3.3
        right_y = -4.2 if frame == 0 else -3.3
    elif mood == "quota_low":
        left_y = -0.3 if frame == 0 else 0.1
        right_y = -0.3 if frame == 0 else 0.1
    elif mood == "stopped":
        left_y = -1.7 if frame == 0 else -2.3
        right_y = -2.3 if frame == 0 else -1.7

    for cl_x, cl_y in ((-6.5, left_y), (4.5, right_y)):
        fill_rect(buf, size, size, gx(cl_x), gy(cl_y), 2.0 * unit, 2.0 * unit, claw)
        fill_rect(buf, size, size, gx(cl_x), gy(cl_y - 1.0), 0.9 * unit, 1.0 * unit, body1)
        fill_rect(buf, size, size, gx(cl_x + 1.3), gy(cl_y - 1.0), 0.9 * unit, 1.0 * unit, body1)

    # 眼睛
    eye_dark = (11, 14, 20)
    if mood in ("idle", "quota_low"):
        fill_rect(buf, size, size, gx(-2.7), gy(-1.0), 1.6 * unit, 0.6 * unit, eye_dark)
        fill_rect(buf, size, size, gx(1.1), gy(-1.0), 1.6 * unit, 0.6 * unit, eye_dark)
    elif mood == "stopped":
        stroke = max(2.0, unit * 0.48)
        draw_line_thick(buf, size, size, gx(-2.7), gy(-1.9), gx(-1.1), gy(-0.3), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(-1.1), gy(-1.9), gx(-2.7), gy(-0.3), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(1.1), gy(-1.9), gx(2.7), gy(-0.3), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(2.7), gy(-1.9), gx(1.1), gy(-0.3), stroke, eye_dark)
    elif mood == "completed":
        stroke = max(2.0, unit * 0.48)
        draw_line_thick(buf, size, size, gx(-2.8), gy(-0.6), gx(-1.9), gy(-1.8), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(-1.9), gy(-1.8), gx(-1.0), gy(-0.6), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(1.0), gy(-0.6), gx(1.9), gy(-1.8), stroke, eye_dark)
        draw_line_thick(buf, size, size, gx(1.9), gy(-1.8), gx(2.8), gy(-0.6), stroke, eye_dark)
    else:
        fill_rect(buf, size, size, gx(-2.6), gy(-2.0), 1.5 * unit, 1.7 * unit, eye_dark)
        fill_rect(buf, size, size, gx(1.1), gy(-2.0), 1.5 * unit, 1.7 * unit, eye_dark)
        fill_rect(buf, size, size, gx(-2.4), gy(-1.9), 0.6 * unit, 0.6 * unit, (255, 255, 255))
        fill_rect(buf, size, size, gx(1.3), gy(-1.9), 0.6 * unit, 0.6 * unit, (255, 255, 255))

    # 专属小道具（大号背屏精灵）
    if size >= 160:
        if mood == "working":
            fill_rect(buf, size, size, gx(-3.8), gy(3.4), 7.6 * unit, 1.05 * unit, (30, 41, 59))
            k1 = accent1 if frame == 0 else accent2
            k2 = accent2 if frame == 0 else accent1
            fill_rect(buf, size, size, gx(-3.1), gy(3.65), 1.2 * unit, 0.45 * unit, k1)
            fill_rect(buf, size, size, gx(-1.3), gy(3.65), 1.2 * unit, 0.45 * unit, k2)
            fill_rect(buf, size, size, gx(0.5), gy(3.65), 1.2 * unit, 0.45 * unit, k1)
            fill_rect(buf, size, size, gx(2.3), gy(3.65), 0.9 * unit, 0.45 * unit, (248, 250, 252))
        elif mood == "approval":
            sign_y = right_y - 3.6
            fill_rect(buf, size, size, gx(5.0), gy(sign_y), 2.5 * unit, 2.9 * unit, (251, 191, 36))
            fill_rect(buf, size, size, gx(5.85), gy(sign_y + 0.45), 0.8 * unit, 1.35 * unit, (17, 24, 39))
            fill_rect(buf, size, size, gx(5.85), gy(sign_y + 2.05), 0.8 * unit, 0.5 * unit, (17, 24, 39))
        elif mood == "quota_low":
            draw_line_thick(buf, size, size, gx(4.6), gy(1.2), gx(7.4), gy(2.8), max(2.0, unit * 0.42), (245, 158, 11))
            fill_rect(buf, size, size, gx(6.9), gy(2.2), 1.3 * unit, 1.2 * unit, (251, 191, 36))
        elif mood == "completed":
            spark = (253, 224, 71) if frame == 0 else (167, 243, 208)
            fill_rect(buf, size, size, gx(-6.2), gy(-5.8), 0.9 * unit, 0.9 * unit, spark)
            fill_rect(buf, size, size, gx(5.4), gy(-5.4), 0.9 * unit, 0.9 * unit, (56, 189, 248))

    return encode_png(size, size, buf)


def render_bg_png(c1: tuple[int, int, int], c2: tuple[int, int, int], aod: bool = False) -> bytes:
    """
    渲染 976x596 暗黑 OLED 氛围光晕背景：
    左侧 x < 296 保持纯黑（避开双摄遮挡），右侧平滑渲染双光源径向光晕。
    """
    w, h = 976, 596
    buf = bytearray(w * h * 4)
    # 先全铺不透明纯黑
    for i in range(3, len(buf), 4):
        buf[i] = 255
    if aod:
        return encode_png(w, h, buf)

    # 在右侧安全区渲染柔和双光晕（逐行计算速度极快）
    cx1, cy1, r1 = 540.0, 220.0, 310.0
    cx2, cy2, r2 = 820.0, 440.0, 280.0
    for y in range(h):
        dy1 = (y - cy1) / r1
        dy2 = (y - cy2) / r2
        dy1_sq = dy1 * dy1
        dy2_sq = dy2 * dy2
        row_off = y * w * 4
        for x in range(280, w):
            fade_left = 1.0 if x >= 330 else (x - 280) / 50.0
            dx1 = (x - cx1) / r1
            d1_sq = dx1 * dx1 + dy1_sq
            w1 = max(0.0, 1.0 - d1_sq) ** 2.2 * 0.28 * fade_left

            dx2 = (x - cx2) / r2
            d2_sq = dx2 * dx2 + dy2_sq
            w2 = max(0.0, 1.0 - d2_sq) ** 2.2 * 0.22 * fade_left

            r = int(min(255, 8 + c1[0] * w1 + c2[0] * w2))
            g = int(min(255, 10 + c1[1] * w1 + c2[1] * w2))
            b = int(min(255, 16 + c1[2] * w1 + c2[2] * w2))
            idx = row_off + x * 4
            buf[idx] = r
            buf[idx + 1] = g
            buf[idx + 2] = b
    return encode_png(w, h, buf)


PET_MANIFEST = """<Widget frameRate="30" useVariableUpdater="DateTime.Minute" scaleByDensity="false" screenWidth="1080" version="2" transparentSurface="true">
  <Var name="q200ScreenRatio" type="number" expression="(904 / 572)"/>
  <Var name="p2ScreenRatio" type="number" expression="(976 / 596)"/>
  <Var name="realScreenRatio" type="number" expression="(#view_width / #view_height)"/>
  <Var name="isQ200" type="number" expression="(abs((#realScreenRatio - #q200ScreenRatio)) { abs((#realScreenRatio - #p2ScreenRatio)))"/>
  <Var name="scale" type="number" expression="ifelse(#isQ200,(#view_width / 336),((#view_width / 364) * 1.047))"/>
  <Var name="font_sys" type="string" expression="'/system/fonts/MiSansVF.ttf'"/>

  <Var name="is_aod" type="number" expression="ifelse(eqs(@aod_desk_state,'1'),1,0)" const="true"/>
  <Var name="is_pause" type="number" expression="0" const="true"/>

  <Var name="data" type="jsonO" expression="newJsonObject()" const="true"/>
  <Var name="param_v2" type="jsonO" expression="newJsonObject()" const="true"/>
  <Var name="petInfo" type="jsonO" expression="newJsonObject()" const="true"/>
  <Var name="baseInfo" type="jsonO" expression="newJsonObject()" const="true"/>

  <Var name="mood" type="string" expression="'idle'" const="true"/>
  <Var name="skin" type="string" expression="'coral'" const="true"/>
  <Var name="badge_text" type="string" expression="'待命中'" const="true"/>
  <Var name="title_text" type="string" expression="'已就绪'" const="true"/>
  <Var name="sub_text" type="string" expression="'HyperAgent 守护中'" const="true"/>
  <Var name="accent_color" type="string" expression="'#60A5FA'" const="true"/>
  <Var name="sub_color" type="string" expression="'#CBD5E1'" const="true"/>
  <Var name="pill_bg" type="string" expression="'#2860A5FA'" const="true"/>
  <Var name="bubble_text" type="string" expression="'Zzz'" const="true"/>

  <Var name="crab_frame" type="number" expression="ifelse(#is_aod, 0, int((#time / 420) % 2))"/>
  <Var name="crab_bob" type="number" expression="ifelse(#is_aod, 0, sin(#time / 280) * (3.5 * #scale))"/>

  <Function name="initData">
    <VariableCommand name="raw_str" expression="@miui.focus.param" type="string"/>
    <VariableCommand name="clean_str" expression="strReplaceAll(strReplaceAll(strReplaceAll(@raw_str, '\\n', ''), '\\r', ''), '\\\\', '')" type="string"/>
    <VariableCommand name="data" expression="strToJson(@clean_str)" type="jsonO"/>
    <VariableCommand name="param_v2" expression="jsonGetObject($data, 'param_v2')" type="jsonO"/>
    <VariableCommand name="petInfo" expression="jsonGetObject($param_v2, 'petInfo')" type="jsonO"/>
    <VariableCommand name="baseInfo" expression="jsonGetObject($param_v2, 'baseInfo')" type="jsonO"/>

    <VariableCommand name="v_mood" expression="jsonGetString($petInfo, 'mood')" type="string"/>
    <VariableCommand name="mood" expression="ifelse((len(@v_mood) } 0), @v_mood, 'idle')" type="string"/>
    <VariableCommand name="v_skin" expression="jsonGetString($petInfo, 'skin')" type="string"/>
    <VariableCommand name="skin" expression="ifelse((len(@v_skin) } 0), @v_skin, 'coral')" type="string"/>
    <VariableCommand name="v_badge" expression="jsonGetString($petInfo, 'badge')" type="string"/>
    <VariableCommand name="badge_text" expression="ifelse((len(@v_badge) } 0), @v_badge, 'Agent')" type="string"/>
    <VariableCommand name="v_title" expression="jsonGetString($petInfo, 'title')" type="string"/>
    <VariableCommand name="b_title" expression="jsonGetString($baseInfo, 'title')" type="string"/>
    <VariableCommand name="title_text" expression="ifelse((len(@v_title) } 0), @v_title, ifelse((len(@b_title) } 0), @b_title, '已就绪'))" type="string"/>
    <VariableCommand name="v_sub" expression="jsonGetString($petInfo, 'sub')" type="string"/>
    <VariableCommand name="b_sub" expression="jsonGetString($baseInfo, 'content')" type="string"/>
    <VariableCommand name="sub_text" expression="ifelse((len(@v_sub) } 0), @v_sub, @b_sub)" type="string"/>
    <VariableCommand name="v_acc" expression="jsonGetString($petInfo, 'accent')" type="string"/>
    <VariableCommand name="accent_color" expression="ifelse((len(@v_acc) } 0), @v_acc, '#60A5FA')" type="string"/>
    <VariableCommand name="v_sacc" expression="jsonGetString($petInfo, 'subAccent')" type="string"/>
    <VariableCommand name="sub_color" expression="ifelse((len(@v_sacc) } 0), @v_sacc, '#CBD5E1')" type="string"/>
    <VariableCommand name="v_pbg" expression="jsonGetString($petInfo, 'pillBg')" type="string"/>
    <VariableCommand name="pill_bg" expression="ifelse((len(@v_pbg) } 0), @v_pbg, '#2860A5FA')" type="string"/>
    <VariableCommand name="v_bub" expression="jsonGetString($petInfo, 'bubble')" type="string"/>
    <VariableCommand name="bubble_text" expression="@v_bub" type="string"/>
  </Function>

  <Rectangle w="#view_width" h="#view_height" fillColor="#000000" alpha="255"/>
  <Image x="0" y="0" w="#view_width" h="#view_height" srcExp="'assets/bg_' + @mood + '.png'" alpha="ifelse(#is_aod, 0, 255)"/>
  <Image x="0" y="0" w="#view_width" h="#view_height" srcExp="'assets/bg_aod.png'" alpha="ifelse(#is_aod, 255, 0)"/>

  <Var name="safe_x" type="number" expression="(110 * #scale)"/>
  <Var name="safe_w" type="number" expression="(#view_width - #safe_x - (16 * #scale))"/>

  <!-- 左上角彩色状态胶囊（避开右上角系统时钟） -->
  <Group x="(#safe_x + (16 * #scale))" y="(16 * #scale)">
    <Rectangle w="(86 * #scale)" h="(24 * #scale)" cornerRadiusExp="(12 * #scale)" fillColor="@pill_bg" alpha="ifelse(#is_aod, 120, 255)"/>
    <Text x="(43 * #scale)" y="(12 * #scale)" align="center" alignV="center" size="(11.5 * #scale)" fontPath="@font_sys" fontPathWeight="520" textExp="@badge_text" color="@accent_color" alpha="ifelse(#is_aod, 180, 255)"/>
  </Group>

  <!-- 像素小螃蟹动态双帧主视觉 -->
  <Var name="crab_size" type="number" expression="(84 * #scale)"/>
  <Var name="crab_x" type="number" expression="(#safe_x + (16 * #scale))"/>
  <Var name="crab_y" type="number" expression="(45 * #scale + #crab_bob)"/>
  <Image x="#crab_x" y="#crab_y" w="#crab_size" h="#crab_size" srcExp="'assets/crab_' + @skin + '_' + @mood + '_0.png'" visibility="eq(#crab_frame, 0)" alpha="ifelse(#is_aod, 170, 255)"/>
  <Image x="#crab_x" y="#crab_y" w="#crab_size" h="#crab_size" srcExp="'assets/crab_' + @skin + '_' + @mood + '_1.png'" visibility="eq(#crab_frame, 1)" alpha="ifelse(#is_aod, 170, 255)"/>

  <!-- 小螃蟹旁状态气泡短词 -->
  <Text x="(#crab_x + #crab_size + (10 * #scale))" y="(78 * #scale)" size="(14 * #scale)" fontPath="@font_sys" fontPathWeight="550" textExp="@bubble_text" color="@accent_color" alpha="ifelse(#is_aod, 130, 235)"/>

  <!-- 极简大标题 + 单行彩色副文 -->
  <Text x="(#safe_x + (16 * #scale))" y="(132 * #scale)" width="(#safe_w - (24 * #scale))" align="left" size="(30 * #scale)" fontPath="@font_sys" fontPathWeight="600" textExp="@title_text" color="#FFFFFF" alpha="ifelse(#is_aod, 190, 255)" ellipsis="true"/>
  <Text x="(#safe_x + (16 * #scale))" y="(171 * #scale)" width="(#safe_w - (24 * #scale))" align="left" size="(14 * #scale)" fontPath="@font_sys" fontPathWeight="440" textExp="@sub_text" color="@sub_color" alpha="ifelse(#is_aod, 140, 235)" ellipsis="true"/>

  <ExternalCommands>
    <Trigger action="init">
      <FrameRateCommand rate="30"/>
      <FunctionCommand target="initData"/>
    </Trigger>
    <Trigger action="notification_received">
      <FunctionCommand target="initData"/>
    </Trigger>
    <Trigger action="resume">
      <VariableCommand name="is_pause" expression="0" type="number"/>
      <MultiCommand condition="(! #is_aod)">
        <FrameRateCommand rate="30"/>
        <FunctionCommand target="initData"/>
      </MultiCommand>
    </Trigger>
    <Trigger action="pause">
      <VariableCommand name="is_pause" expression="1" type="number"/>
      <FrameRateCommand rate="0"/>
    </Trigger>
    <Trigger action="enterAod">
      <VariableCommand name="is_aod" expression="1" type="number"/>
      <FrameRateCommand rate="0"/>
    </Trigger>
    <Trigger action="exitAod">
      <VariableCommand name="is_aod" expression="0" type="number"/>
      <FrameRateCommand rate="30"/>
      <FunctionCommand target="initData"/>
    </Trigger>
  </ExternalCommands>
</Widget>
"""

QUOTA_MANIFEST = """<Widget frameRate="15" useVariableUpdater="DateTime.Minute" scaleByDensity="false" screenWidth="1080" version="2" transparentSurface="true">
  <Var name="q200ScreenRatio" type="number" expression="(904 / 572)"/>
  <Var name="p2ScreenRatio" type="number" expression="(976 / 596)"/>
  <Var name="realScreenRatio" type="number" expression="(#view_width / #view_height)"/>
  <Var name="isQ200" type="number" expression="(abs((#realScreenRatio - #q200ScreenRatio)) { abs((#realScreenRatio - #p2ScreenRatio)))"/>
  <Var name="scale" type="number" expression="ifelse(#isQ200,(#view_width / 336),((#view_width / 364) * 1.047))"/>
  <Var name="font_sys" type="string" expression="'/system/fonts/MiSansVF.ttf'"/>

  <Var name="is_aod" type="number" expression="ifelse(eqs(@aod_desk_state,'1'),1,0)" const="true"/>
  <Var name="data" type="jsonO" expression="newJsonObject()" const="true"/>
  <Var name="param_v2" type="jsonO" expression="newJsonObject()" const="true"/>
  <Var name="quotaInfo" type="jsonO" expression="newJsonObject()" const="true"/>

  <Var name="skin" type="string" expression="'coral'" const="true"/>
  <Var name="warn_mode" type="number" expression="0" const="true"/>
  <Var name="codex_pct" type="number" expression="100" const="true"/>
  <Var name="codex_pct_text" type="string" expression="'100%'" const="true"/>
  <Var name="codex_bar_color" type="string" expression="'#34D399'" const="true"/>
  <Var name="codex_reset_text" type="string" expression="'5h 恢复未知'" const="true"/>
  <Var name="codex_plan" type="string" expression="'CODEX'" const="true"/>
  <Var name="codex_weekly_text" type="string" expression="'周用 0%'" const="true"/>
  <Var name="ag_status_text" type="string" expression="'正常可用'" const="true"/>
  <Var name="ag_sub_text" type="string" expression="'Antigravity'" const="true"/>
  <Var name="ag_badge_bg" type="string" expression="'#2834D399'" const="true"/>
  <Var name="ag_badge_color" type="string" expression="'#34D399'" const="true"/>

  <Function name="initData">
    <VariableCommand name="raw_str" expression="@miui.focus.param" type="string"/>
    <VariableCommand name="clean_str" expression="strReplaceAll(strReplaceAll(strReplaceAll(@raw_str, '\\n', ''), '\\r', ''), '\\\\', '')" type="string"/>
    <VariableCommand name="data" expression="strToJson(@clean_str)" type="jsonO"/>
    <VariableCommand name="param_v2" expression="jsonGetObject($data, 'param_v2')" type="jsonO"/>
    <VariableCommand name="quotaInfo" expression="jsonGetObject($param_v2, 'quotaInfo')" type="jsonO"/>

    <VariableCommand name="v_skin" expression="jsonGetString($quotaInfo, 'skin')" type="string"/>
    <VariableCommand name="skin" expression="ifelse((len(@v_skin) } 0), @v_skin, 'coral')" type="string"/>
    <VariableCommand name="warn_mode" expression="jsonGetInt($quotaInfo, 'warnMode')" type="number"/>
    <VariableCommand name="codex_pct" expression="jsonGetInt($quotaInfo, 'codexPct')" type="number"/>
    <VariableCommand name="v_cpct" expression="jsonGetString($quotaInfo, 'codexPctText')" type="string"/>
    <VariableCommand name="codex_pct_text" expression="ifelse((len(@v_cpct) } 0), @v_cpct, '待同步')" type="string"/>
    <VariableCommand name="v_cbar" expression="jsonGetString($quotaInfo, 'codexBarColor')" type="string"/>
    <VariableCommand name="codex_bar_color" expression="ifelse((len(@v_cbar) } 0), @v_cbar, '#34D399')" type="string"/>
    <VariableCommand name="v_crst" expression="jsonGetString($quotaInfo, 'codexResetText')" type="string"/>
    <VariableCommand name="codex_reset_text" expression="ifelse((len(@v_crst) } 0), @v_crst, '')" type="string"/>
    <VariableCommand name="v_cplan" expression="jsonGetString($quotaInfo, 'codexPlan')" type="string"/>
    <VariableCommand name="codex_plan" expression="ifelse((len(@v_cplan) } 0), @v_cplan, 'CODEX')" type="string"/>
    <VariableCommand name="v_cwk" expression="jsonGetString($quotaInfo, 'codexWeeklyText')" type="string"/>
    <VariableCommand name="codex_weekly_text" expression="@v_cwk" type="string"/>
    <VariableCommand name="v_agst" expression="jsonGetString($quotaInfo, 'agStatusText')" type="string"/>
    <VariableCommand name="ag_status_text" expression="ifelse((len(@v_agst) } 0), @v_agst, '正常可用')" type="string"/>
    <VariableCommand name="v_agsub" expression="jsonGetString($quotaInfo, 'agSubText')" type="string"/>
    <VariableCommand name="ag_sub_text" expression="ifelse((len(@v_agsub) } 0), @v_agsub, 'Antigravity')" type="string"/>
    <VariableCommand name="v_agbg" expression="jsonGetString($quotaInfo, 'agBadgeBg')" type="string"/>
    <VariableCommand name="ag_badge_bg" expression="ifelse((len(@v_agbg) } 0), @v_agbg, '#2834D399')" type="string"/>
    <VariableCommand name="v_agcol" expression="jsonGetString($quotaInfo, 'agBadgeColor')" type="string"/>
    <VariableCommand name="ag_badge_color" expression="ifelse((len(@v_agcol) } 0), @v_agcol, '#34D399')" type="string"/>
  </Function>

  <Rectangle w="#view_width" h="#view_height" fillColor="#000000" alpha="255"/>
  <Image x="0" y="0" w="#view_width" h="#view_height" srcExp="ifelse(#warn_mode, 'assets/bg_quota_warn.png', 'assets/bg_quota.png')" alpha="ifelse(#is_aod, 0, 255)"/>
  <Image x="0" y="0" w="#view_width" h="#view_height" srcExp="'assets/bg_aod.png'" alpha="ifelse(#is_aod, 255, 0)"/>

  <Var name="safe_x" type="number" expression="(112 * #scale)"/>
  <Var name="card_w" type="number" expression="(#view_width - #safe_x - (16 * #scale))"/>

  <!-- 顶部栏（避开右上角系统时钟） -->
  <Text x="(#safe_x + (4 * #scale))" y="(15 * #scale)" size="(15 * #scale)" fontPath="@font_sys" fontPathWeight="560" text="AI 能量舱" color="#E2E8F0" alpha="ifelse(#is_aod, 160, 255)"/>
  <Image x="(#safe_x + (86 * #scale))" y="(11 * #scale)" w="(24 * #scale)" h="(24 * #scale)" srcExp="'assets/crab_mini_' + @skin + '.png'" alpha="ifelse(#is_aod, 150, 255)"/>

  <!-- 上半能量舱：Codex -->
  <Group x="#safe_x" y="(44 * #scale)">
    <Rectangle w="#card_w" h="(86 * #scale)" cornerRadiusExp="(18 * #scale)" fillColor="#16FFFFFF" alpha="ifelse(#is_aod, 70, 255)"/>
    <Text x="(14 * #scale)" y="(12 * #scale)" size="(13 * #scale)" fontPath="@font_sys" fontPathWeight="500" textExp="@codex_plan" color="#94A3B8"/>
    <Text x="(#card_w - (14 * #scale))" y="(9 * #scale)" align="right" size="(22 * #scale)" fontPath="@font_sys" fontPathWeight="650" textExp="@codex_pct_text" color="@codex_bar_color"/>

    <Var name="bar_w" type="number" expression="(#card_w - (28 * #scale))"/>
    <Var name="fill_w" type="number" expression="max((6 * #scale), (#bar_w * min(100, max(0, #codex_pct)) / 100))"/>
    <Rectangle x="(14 * #scale)" y="(42 * #scale)" w="#bar_w" h="(12 * #scale)" cornerRadiusExp="(6 * #scale)" fillColor="#26FFFFFF"/>
    <Rectangle x="(14 * #scale)" y="(42 * #scale)" w="#fill_w" h="(12 * #scale)" cornerRadiusExp="(6 * #scale)" fillColor="@codex_bar_color" visibility="(#codex_pct } 0)"/>

    <Text x="(14 * #scale)" y="(62 * #scale)" size="(12 * #scale)" fontPath="@font_sys" fontPathWeight="440" textExp="@codex_reset_text" color="#CBD5E1"/>
    <Text x="(#card_w - (14 * #scale))" y="(62 * #scale)" align="right" size="(12 * #scale)" fontPath="@font_sys" fontPathWeight="440" textExp="@codex_weekly_text" color="#94A3B8"/>
  </Group>

  <!-- 下半能量舱：Antigravity -->
  <Group x="#safe_x" y="(140 * #scale)">
    <Rectangle w="#card_w" h="(58 * #scale)" cornerRadiusExp="(18 * #scale)" fillColor="#16FFFFFF" alpha="ifelse(#is_aod, 70, 255)"/>
    <Text x="(14 * #scale)" y="(10 * #scale)" size="(14 * #scale)" fontPath="@font_sys" fontPathWeight="560" text="Antigravity" color="#F8FAFC"/>
    <Text x="(14 * #scale)" y="(32 * #scale)" width="(#card_w - (116 * #scale))" size="(12 * #scale)" fontPath="@font_sys" fontPathWeight="420" textExp="@ag_sub_text" color="#94A3B8" ellipsis="true"/>
    <Rectangle x="(#card_w - (96 * #scale))" y="(15 * #scale)" w="(84 * #scale)" h="(28 * #scale)" cornerRadiusExp="(14 * #scale)" fillColor="@ag_badge_bg"/>
    <Text x="(#card_w - (54 * #scale))" y="(29 * #scale)" align="center" alignV="center" size="(12 * #scale)" fontPath="@font_sys" fontPathWeight="560" textExp="@ag_status_text" color="@ag_badge_color"/>
  </Group>

  <ExternalCommands>
    <Trigger action="init,notification_received,resume,exitAod">
      <FunctionCommand target="initData"/>
    </Trigger>
    <Trigger action="enterAod">
      <VariableCommand name="is_aod" expression="1" type="number"/>
      <FrameRateCommand rate="0"/>
    </Trigger>
    <Trigger action="exitAod">
      <VariableCommand name="is_aod" expression="0" type="number"/>
      <FrameRateCommand rate="15"/>
    </Trigger>
  </ExternalCommands>
</Widget>
"""

VAR_CONFIG_XML = '<?xml version="1.0" encoding="UTF-8"?>\n<WidgetConfig version="1" des="HyperAgent REAREye MAML Template"/>\n'
STRINGS_XML = '<?xml version="1.0" encoding="UTF-8"?>\n<resources>\n  <string name="language">zh_CN</string>\n  <string name="RTL">0</string>\n</resources>\n'


def write_zip_template(out_path: Path, manifest_xml: str, assets: dict[str, bytes]) -> None:
    # 校验 XML 合法性（替换 MAML 专用 `{` `}` 运算符做语法验证）
    sanitized = manifest_xml.replace(" { ", " &lt; ").replace(" } ", " &gt; ")
    ET.fromstring(sanitized)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("manifest.xml", manifest_xml.encode("utf-8"))
        zf.writestr("var_config.xml", VAR_CONFIG_XML.encode("utf-8"))
        zf.writestr("strings/strings.xml", STRINGS_XML.encode("utf-8"))
        for rel_path, data in assets.items():
            zf.writestr(rel_path, data)


def main() -> None:
    pet_assets: dict[str, bytes] = {
        "assets/bg_aod.png": render_bg_png((0, 0, 0), (0, 0, 0), aod=True),
    }
    for mood, (c1, c2) in BG_THEMES.items():
        pet_assets[f"assets/bg_{mood}.png"] = render_bg_png(c1, c2, aod=False)
    for skin in SKINS:
        for mood in MOODS:
            for frame in (0, 1):
                pet_assets[f"assets/crab_{skin}_{mood}_{frame}.png"] = render_crab_png(224, skin, mood, frame)

    pet_zip = OUT_DIR / "hyper_agent_pet.zip"
    write_zip_template(pet_zip, PET_MANIFEST, pet_assets)

    quota_assets: dict[str, bytes] = {
        "assets/bg_aod.png": render_bg_png((0, 0, 0), (0, 0, 0), aod=True),
        "assets/bg_quota.png": render_bg_png((56, 189, 248), (139, 92, 246), aod=False),
        "assets/bg_quota_warn.png": render_bg_png((251, 113, 133), (245, 158, 11), aod=False),
    }
    for skin in SKINS:
        quota_assets[f"assets/crab_mini_{skin}.png"] = render_crab_png(96, skin, "completed", 0)

    quota_zip = OUT_DIR / "hyper_agent_quota.zip"
    write_zip_template(quota_zip, QUOTA_MANIFEST, quota_assets)

    print(f"Generated {pet_zip} ({pet_zip.stat().st_size} bytes, {len(pet_assets)} assets)")
    print(f"Generated {quota_zip} ({quota_zip.stat().st_size} bytes, {len(quota_assets)} assets)")


if __name__ == "__main__":
    main()
