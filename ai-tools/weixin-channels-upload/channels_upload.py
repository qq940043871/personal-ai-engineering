#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""视频号半自动上传：脚本负责上传视频 + 填标题话题，人工确认后自己点“发表”。

用法（用装好 playwright 的解释器，本机固定为 anaconda python）：
    PY="C:/Users/qq940/anaconda3/python.exe"

    # 首次：扫码登录，登录态保存到 channels_state.json
    "$PY" channels_upload.py login

    # 以后：上传 + 填写，然后人工在浏览器里点“发表”
    "$PY" channels_upload.py prepare \
        --video "D:/path/to/video.mp4" \
        --title "RAG 全链路：九个环节" \
        --tags "RAG,AI,架构"

设计原则：脚本绝不碰发布按钮。最后一步永远由人在真实浏览器里确认，
既省掉重复上传/填写的苦力，也不把账号交给一段模拟点击的代码。
"""
import argparse
import asyncio
import sys
import time
from pathlib import Path

try:
    from playwright.async_api import async_playwright
except ImportError:
    sys.exit("缺少 playwright。用 C:/Users/qq940/anaconda3/python.exe 运行本脚本。")

ROOT = Path(__file__).resolve().parent
STATE_FILE = ROOT / "channels_state.json"
CREATE_URL = "https://channels.weixin.qq.com/platform/post/create"
HOME_URL = "https://channels.weixin.qq.com/"


def msg(*args):
    print(*args, flush=True)


async def page_text(page) -> str:
    """读微前端（wujie）实际内容。页面有两个 body：外层空、子层才是真内容。"""
    bodies = page.locator("body")
    n = await bodies.count()
    best = ""
    for i in range(n):
        try:
            t = await bodies.nth(i).inner_text(timeout=2000)
            if len(t) > len(best):
                best = t
        except Exception:
            pass
    return best


# --------------------------------------------------------------------------
# 登录：有头浏览器扫码，登录态落盘复用
# --------------------------------------------------------------------------
async def cmd_login():
    """打开用户可见的最大化浏览器窗口，扫实时码后自动保存登录态。"""
    sentinel = ROOT / "LOGIN_DONE"  # 兜底：助手可创建此文件强制保存
    if sentinel.exists():
        sentinel.unlink()
    shot = ROOT / "login_page.png"  # 整页截图，仅用于助手诊断窗口状态
    async with async_playwright() as p:
        browser = await p.chromium.launch(
            headless=False,
            args=[
                "--start-maximized",
                "--new-window",
                "--remote-debugging-port=9222",  # 便于助手通过 CDP 检查
                "--disable-blink-features=AutomationControlled",
            ],
        )
        ctx = await browser.new_context(viewport=None)  # 跟随窗口实际尺寸
        page = await ctx.new_page()
        msg("[1/3] 打开视频号助手登录页（浏览器窗口已弹出，请切到它）...")
        await page.goto(HOME_URL, timeout=60000, wait_until="domcontentloaded")
        await page.bring_to_front()
        await asyncio.sleep(3)
        try:
            await page.screenshot(path=str(shot), full_page=False)
            msg(f"  页面截图（诊断用）: {shot}")
        except Exception as exc:
            msg(f"  截图失败（不影响登录）: {str(exc)[:100]}")
        msg(f"  当前页面: {page.url} | cookie 数: {len(await ctx.cookies())}")
        msg("[2/3] 请在浏览器窗口里用微信「扫一扫」扫描屏幕上实时显示的二维码，")
        msg("      并在手机上点确认。不要扫之前推送的静态截图（那已失效）。")
        msg("[3/3] 等待登录成功（最长 10 分钟，检测到自动保存）...")

        deadline = time.monotonic() + 600
        saved = False
        last_report = 0
        while time.monotonic() < deadline:
            if sentinel.exists():
                msg("收到 LOGIN_DONE 信号，强制保存。")
                saved = True
                break
            try:
                url = page.url
                cookies = await ctx.cookies()
                elapsed = int(time.monotonic() - (deadline - 600))
                if elapsed - last_report >= 30:
                    msg(f"  等待中... {elapsed}s | 页面: {url.split('/')[-1][:30]} | cookies: {len(cookies)}")
                    last_report = elapsed
                # 视频号登录后只有 2 个 cookie（sessionid + wxuin），不能用数量阈值判断
                names = {c.get("name") for c in cookies}
                if "login" not in url and "sessionid" in names:
                    msg(f"检测到登录成功（sessionid 已出现，共 {len(cookies)} 个 cookie），2 秒后保存...")
                    await asyncio.sleep(2)
                    saved = True
                    break
            except Exception:
                pass
            await asyncio.sleep(2)

        if not saved:
            msg("等待超时（10 分钟），未检测到登录。")
            await browser.close()
            return 1

        await ctx.storage_state(path=str(STATE_FILE))
        size = STATE_FILE.stat().st_size if STATE_FILE.exists() else 0
        msg(f"登录态已保存: {STATE_FILE} ({size} bytes)")
        msg(f"当前页面: {page.url}")
        await browser.close()
        return 0


# --------------------------------------------------------------------------
# 文件上传：普通定位 → shadow DOM 标记 → CDP 穿透，三级兜底
# --------------------------------------------------------------------------
async def upload_video(page, video_path: Path) -> str:
    # ① Playwright 原生 locator（能穿透 open shadow DOM）
    try:
        await page.locator('input[type="file"]').first.set_input_files(
            str(video_path), timeout=8000
        )
        return "原生 locator"
    except Exception as exc:
        msg(f"  ① 原生定位失败: {str(exc)[:100]}")

    # ② 注入 JS，给所有 shadow root 里的 file input 打标记
    try:
        n = await page.evaluate("""() => {
            let hits = [];
            const walk = (root) => {
                root.querySelectorAll('input[type=file]').forEach(el => hits.push(el));
                root.querySelectorAll('*').forEach(el => {
                    if (el.shadowRoot) walk(el.shadowRoot);
                });
            };
            walk(document);
            hits.forEach((el, i) => el.setAttribute('data-wb-file', String(i)));
            return hits.length;
        }""")
        for i in range(n or 0):
            try:
                await page.locator(f'[data-wb-file="{i}"]').set_input_files(
                    str(video_path), timeout=8000
                )
                return f"shadow DOM 标记 #{i}"
            except Exception:
                continue
        msg("  ② shadow DOM 标记未成功")
    except Exception as exc:
        msg(f"  ② JS 注入失败: {str(exc)[:100]}")

    # ③ CDP 递归找 input（pierce 可穿透 closed shadow DOM）
    try:
        session = await page.context.new_cdp_session(page)
        doc = await session.send("DOM.getDocument", {"depth": -1, "pierce": True})

        def find(node):
            if node.get("nodeName") == "INPUT":
                attrs = node.get("attributes", [])
                for i in range(0, len(attrs) - 1, 2):
                    if attrs[i] == "type" and attrs[i + 1] == "file":
                        return node["nodeId"]
            for child in node.get("children", []):
                hit = find(child)
                if hit:
                    return hit
            for sr in node.get("shadowRoots", []):
                hit = find(sr)
                if hit:
                    return hit
            return None

        node_id = find(doc["root"])
        if node_id:
            await session.send("DOM.setFileInputFiles", {
                "files": [str(video_path)], "nodeId": node_id,
            })
            return "CDP setFileInputFiles"
    except Exception as exc:
        msg(f"  ③ CDP 失败: {str(exc)[:100]}")

    raise RuntimeError("三种方式都没找到文件上传控件——页面可能改版了，请用 --headed 人工看一眼")


async def set_cover(page, cover_path: Path) -> bool:
    """上传视频后设置封面。封面 input 在视频上传完成才出现。

    视频号封面控件：input[type=file][accept*="image"]（Vue 组件，藏在 DOM 里）。
    直接 set_input_files 通常即可触发；若封面预览未更新则提示人工设置。
    """
    for attempt in range(3):
        try:
            inp = page.locator('input[type="file"][accept*="image"]').first
            if await inp.count() == 0:
                await asyncio.sleep(2)
                continue
            await inp.set_input_files(str(cover_path), timeout=8000)
            await asyncio.sleep(3)

            # 检查是否弹出裁剪对话框（有"完成"按钮即视为成功）
            body = await page_text(page)
            if "裁剪" in body:
                for label in ["完成", "确认", "确定"]:
                    btn = page.get_by_text(label, exact=True)
                    for i in range(await btn.count()):
                        if await btn.nth(i).is_visible():
                            await btn.nth(i).click()
                            msg(f"  封面裁剪已确认（点击「{label}」）")
                            await asyncio.sleep(2)
                            return True
            msg("  封面文件已提交（未检测到裁剪对话框，可能直接生效）")
            return True
        except Exception as exc:
            msg(f"  封面设置第 {attempt + 1} 次失败: {str(exc)[:100]}")
            await asyncio.sleep(2)
    return False


async def fill_title_and_tags(page, title: str, tags: list):
    editor = page.locator("div.input-editor").first
    await editor.click()
    await page.keyboard.type(title)
    await page.keyboard.press("Enter")
    for tag in tags:
        await page.keyboard.type("#" + tag)
        await page.keyboard.press("Space")
        await asyncio.sleep(0.3)
    return len(tags)


async def wait_upload_done(page, timeout: int = 240):
    """等上传真正完成：视频区出现缩略图/文件名，且无格式错误提示。"""
    for i in range(timeout):
        try:
            # 页面已跳到视频列表 = 已发表（人工点了发表），立即收工
            if "/post/list" in page.url:
                msg("  页面已跳到视频管理列表，视频应已发表，停止等待。")
                return True
            body = await page_text(page)  # 微前端有两个 body，必须取内容那个
            # 格式/解码错误——立即失败，别傻等按钮
            if "不支持此视频格式" in body or ("H.264" in body and "建议" in body):
                msg("  检测到「浏览器不支持此视频格式」错误，请用系统 Chrome 重跑。")
                return False
            # 上传成功的可靠信号：封面预览区出现（上传视频后才渲染）
            if "封面预览" in body or "视频描述" in body:
                btn = page.get_by_role("button", name="发表").first
                if await btn.count() and not await btn.is_disabled():
                    msg(f"  上传/转码完成（约 {i}s）")
                    return True
        except Exception:
            pass
        if i and i % 30 == 0:
            msg(f"  还在上传转码... {i}s")
        await asyncio.sleep(1)
    return False


# --------------------------------------------------------------------------
# prepare：上传 + 填写，然后停下来等人
# --------------------------------------------------------------------------
async def cmd_prepare(args):
    video = Path(args.video).resolve()
    if not video.is_file():
        sys.exit(f"视频文件不存在: {video}")
    if not STATE_FILE.exists():
        sys.exit("没有登录态，请先运行: python channels_upload.py login")

    tags = [t.strip().lstrip("#") for t in args.tags.split(",") if t.strip()]

    async with async_playwright() as p:
        # 必须用系统 Chrome：Playwright 精简版 Chromium 无 H.264 解码器，
        # 视频号前端会判「不支持此视频格式」导致上传失败。
        browser = await p.chromium.launch(
            headless=False, channel="chrome",
            args=["--start-maximized", "--new-window", "--remote-debugging-port=9223",
                  "--disable-blink-features=AutomationControlled"],
        )
        ctx = await browser.new_context(
            storage_state=str(STATE_FILE),
            viewport=None,
        )
        page = await ctx.new_page()
        msg("[1/6] 打开发表页...")
        await page.goto(CREATE_URL, timeout=60000, wait_until="domcontentloaded")
        await page.bring_to_front()
        await asyncio.sleep(2)
        if "login" in page.url or "passport" in page.url:
            msg("登录态已失效，请重新运行 login。")
            await browser.close()
            return 1

        msg(f"[2/6] 上传视频: {video.name} ({video.stat().st_size/1048576:.1f} MB)")
        how = await upload_video(page, video)
        msg(f"  上传方式: {how}")

        msg("[3/6] 填写标题与话题...")
        n = await fill_title_and_tags(page, args.title, tags)
        msg(f"  标题: {args.title} | 话题: {n} 个")

        msg("[4/6] 等待上传/转码完成（这一步经常要几分钟）...")
        ok = await wait_upload_done(page, timeout=args.wait)
        if not ok:
            msg("  等待超时：视频可能仍在转码，或按钮状态没识别到。请在浏览器里确认。")

        if args.cover:
            cover = Path(args.cover).resolve()
            if not cover.is_file():
                msg(f"  封面文件不存在: {cover}，跳过封面设置")
            else:
                msg(f"[5/6] 设置封面: {cover.name}")
                if not await set_cover(page, cover):
                    msg("  封面自动设置失败，请在浏览器里手动点「编辑 → 上传封面」")
        else:
            msg("[5/6] 未指定封面，跳过（视频号会自动抓视频帧，建议手动设封面）")

        # 顺手刷新登录态（cookie 可能在操作中被续期）
        await ctx.storage_state(path=str(STATE_FILE))

        shot = ROOT / "pre_publish.png"
        await page.screenshot(path=str(shot), full_page=True)
        msg(f"[6/6] 已截图留档: {shot}")
        msg("")
        msg("=" * 64)
        msg("接下来交给你：在浏览器里检查封面 / 话题 / AI 生成标识 / 原创声明，")
        msg("确认无误后自己点「发表」。脚本不会替你按这个按钮。")
        msg("AI 生成内容请按《人工智能生成合成内容标识办法》显著标识。")
        msg("检查完并发布后，告诉助手创建 PUBLISH_DONE 文件关闭浏览器。")
        msg("=" * 64)
        done = ROOT / "PUBLISH_DONE"  # 兜底：助手可创建此文件收工
        if done.exists():
            done.unlink()
        deadline = time.monotonic() + 900  # 留 15 分钟给人工核对/发布
        while time.monotonic() < deadline:
            if done.exists():
                msg("收到 PUBLISH_DONE 信号，关闭浏览器。")
                done.unlink()
                break
            await asyncio.sleep(2)
        await browser.close()
        return 0


def main():
    ap = argparse.ArgumentParser(description="视频号半自动上传（人工点发表）")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("login", help="首次扫码登录并保存登录态")

    prep = sub.add_parser("prepare", help="上传视频 + 填文案，人工确认发布")
    prep.add_argument("--video", required=True, help="本地 MP4 路径")
    prep.add_argument("--title", required=True, help="视频标题")
    prep.add_argument("--tags", default="", help="话题标签，逗号分隔")
    prep.add_argument("--cover", default="", help="封面图片路径（jpg/png，可选）")
    prep.add_argument("--wait", type=int, default=240, help="等待转码秒数，默认 240")
    args = ap.parse_args()

    if args.cmd == "login":
        return asyncio.run(cmd_login())
    return asyncio.run(cmd_prepare(args))


if __name__ == "__main__":
    sys.exit(main())
