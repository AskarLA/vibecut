"""
Обучение нейросети «ИИ-улучшение» VibeCut и генерация app/src/main/java/com/vibecut/app/export/EnhanceWeights.kt.

Сеть крошечная (≈1.4 тыс. весов), чтобы шейдер на телефоне считал её в реальном времени и в превью, и в экспорте.
Учится по яркости Y: на вход — испорченный кадр (уменьшен и растянут обратно билинейно, как приближение
в редакторе; квадраты JPEG; размытие; шум), на выход — остаток до чистого кадра.

Запуск: python scripts/enhance_train.py <папка с картинками> [итераций]
"""
import io
import multiprocessing as mp
import os
import random
import sys

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageFilter

PATCH = 64
BORDER = 6
POOL = 16000
C = 8
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_KT = os.path.join(ROOT, "app", "src", "main", "java", "com", "vibecut", "app", "export", "EnhanceWeights.kt")


def to_y(img):
    a = np.asarray(img.convert("RGB"), dtype=np.float32) / 255.0
    return a[..., 0] * 0.299 + a[..., 1] * 0.587 + a[..., 2] * 0.114


def degrade(hr):
    """hr — RGB-патч PATCH×PATCH. Возвращает (вход, цель) по яркости."""
    img = hr
    if random.random() < 0.3:
        img = img.filter(ImageFilter.GaussianBlur(random.uniform(0.3, 1.0)))
    s = 1.0 if random.random() < 0.25 else random.uniform(1.2, 3.2)
    if s > 1.0:
        lw = max(8, round(PATCH / s))
        img = img.resize((lw, lw), random.choice([Image.BICUBIC, Image.BOX, Image.BILINEAR]))
    if random.random() < 0.75:
        buf = io.BytesIO()
        img.save(buf, "JPEG", quality=random.randint(25, 85))
        buf.seek(0)
        img = Image.open(buf).convert("RGB")
    if img.size[0] != PATCH:
        img = img.resize((PATCH, PATCH), Image.BILINEAR)  # как растягивает GPU
    x = to_y(img)
    if random.random() < 0.3:
        x = x + np.random.normal(0, random.uniform(0.003, 0.015), x.shape).astype(np.float32)
    return np.clip(x, 0, 1), to_y(hr)


def load_images(folder):
    out = []
    for dp, _, fs in os.walk(folder):
        for f in fs:
            if f.lower().endswith((".jpg", ".jpeg", ".png")):
                try:
                    im = Image.open(os.path.join(dp, f)).convert("RGB")
                    if min(im.size) >= PATCH * 2:
                        out.append(im)
                except Exception:
                    pass
    return out


def batch(images, n):
    xs, ys = [], []
    for _ in range(n):
        im = random.choice(images)
        # Масштаб исходника: так сеть видит детали разной крупности.
        k = random.uniform(0.6, 1.0)
        if k < 0.98:
            im = im.resize((max(PATCH, int(im.width * k)), max(PATCH, int(im.height * k))), Image.BICUBIC)
        x0 = random.randint(0, im.width - PATCH)
        y0 = random.randint(0, im.height - PATCH)
        p = im.crop((x0, y0, x0 + PATCH, y0 + PATCH))
        if random.random() < 0.5:
            p = p.transpose(Image.FLIP_LEFT_RIGHT)
        x, y = degrade(p)
        xs.append(x)
        ys.append(y)
    return torch.from_numpy(np.stack(xs)[:, None]), torch.from_numpy(np.stack(ys)[:, None])


_IMAGES = None


def _init(folder, seed):
    global _IMAGES
    _IMAGES = load_images(folder)
    random.seed(seed + os.getpid())
    np.random.seed((seed + os.getpid()) % 2**31)


def _chunk(args):
    n, val = args
    imgs = _IMAGES[:30] if val else _IMAGES[30:]
    x, y = batch(imgs, n)
    return x.numpy().astype(np.float16), y.numpy().astype(np.float16)


def make_pool(folder, n, val, seed):
    """Пары (испорченный, чистый) заранее и на всех ядрах: так обучение не ждёт PIL."""
    with mp.Pool(max(1, (os.cpu_count() or 4) - 1), initializer=_init, initargs=(folder, seed)) as pool:
        parts = pool.map(_chunk, [(500, val)] * (n // 500))
    xs = torch.from_numpy(np.concatenate([p[0] for p in parts])).float()
    ys = torch.from_numpy(np.concatenate([p[1] for p in parts])).float()
    return xs, ys


def q8(x):
    """clamp(0,1) + округление до 1/255, как при записи в RGBA8-текстуру (градиент — как без округления)."""
    x = x.clamp(0, 1)
    return x + (torch.round(x * 255) / 255 - x).detach()


class Net(nn.Module):
    def __init__(self):
        super().__init__()
        self.l1 = nn.Conv2d(1, C, 5, padding=2, padding_mode="replicate")
        self.l2 = nn.Conv2d(C, C, 3, padding=1, padding_mode="replicate")
        self.l3 = nn.Conv2d(C, C, 3, padding=1, padding_mode="replicate")
        self.l4 = nn.Conv2d(C, 1, 3, padding=1, padding_mode="replicate")
        nn.init.zeros_(self.l4.weight)
        nn.init.zeros_(self.l4.bias)

    def forward(self, x):
        h = q8(self.l1(x))
        h = q8(self.l2(h))
        h = q8(self.l3(h))
        return x + self.l4(h)


def psnr(a, b):
    m = F.mse_loss(a, b).item()
    return 10 * np.log10(1.0 / max(m, 1e-10))


def fmt(arr):
    vals = [f"{v:.7f}f" for v in arr.reshape(-1).tolist()]
    lines = [", ".join(vals[i:i + 8]) for i in range(0, len(vals), 8)]
    return "floatArrayOf(\n        " + ",\n        ".join(lines) + ",\n    )"


def write_kt(net, note):
    w = {k: v.detach().numpy() for k, v in net.state_dict().items()}
    # W4: [1, 8, 3, 3] → [(i*3+ky)*3+kx]
    body = f'''package com.vibecut.app.export

/**
 * Веса нейросети «ИИ-улучшение» (файл генерируется scripts/enhance_train.py — руками не править).
 * Сеть по яркости Y: L1 5×5 1→8, L2 3×3 8→8, L3 3×3 8→8, L4 3×3 8→1 (остаток яркости).
 * Активация после L1–L3: clamp(x, 0, 1) — так промежуточные слои без потерь лежат в RGBA8-текстурах.
 * Индексы: ky — строки кадра СВЕРХУ вниз, kx — слева направо.
 *  W1[(o*5+ky)*5+kx], W2/W3[((o*8+i)*3+ky)*3+kx], W4[(i*3+ky)*3+kx].
 * {note}
 */
object EnhanceWeights {{
    const val C = 8
    /** false — заглушка до обучения: сеть ничего не меняет. */
    const val TRAINED = true
    val W1 = {fmt(w["l1.weight"])}
    val B1 = {fmt(w["l1.bias"])}
    val W2 = {fmt(w["l2.weight"])}
    val B2 = {fmt(w["l2.bias"])}
    val W3 = {fmt(w["l3.weight"])}
    val B3 = {fmt(w["l3.bias"])}
    val W4 = {fmt(w["l4.weight"])}
    val B4 = {fmt(w["l4.bias"])}
}}
'''
    with open(OUT_KT, "w", encoding="utf-8", newline="\n") as f:
        f.write(body)


def main():
    folder = sys.argv[1]
    iters = int(sys.argv[2]) if len(sys.argv) > 2 else 5000
    random.seed(1)
    np.random.seed(1)
    torch.manual_seed(1)
    torch.set_num_threads(8)
    # Порядок файлов в os.walk стабилен — первые 30 картинок идут на проверку во всех процессах.
    n_imgs = len(load_images(folder))
    tx, ty = make_pool(folder, POOL, False, 1)
    vx, vy = make_pool(folder, 500, True, 7)
    print(f"картинок {n_imgs} (30 на проверку), пар для обучения {len(tx)}", flush=True)
    train_imgs = range(n_imgs - 30)
    net = Net()
    opt = torch.optim.Adam(net.parameters(), lr=2e-3)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, iters, eta_min=1e-5)
    crop = slice(BORDER, PATCH - BORDER)
    for it in range(1, iters + 1):
        idx = torch.randint(0, len(tx), (64,))
        x, y = tx[idx], ty[idx]
        if random.random() < 0.5:  # переворот по вертикали — бесплатное разнообразие
            x, y = x.flip(2), y.flip(2)
        out = net(x)
        loss = F.l1_loss(out[..., crop, crop], y[..., crop, crop])
        opt.zero_grad()
        loss.backward()
        opt.step()
        sched.step()
        if it % 500 == 0 or it == iters:
            with torch.no_grad():
                vo = net(vx)
            print(f"{it}: loss {loss.item():.4f}  PSNR вход {psnr(vx[..., crop, crop], vy[..., crop, crop]):.2f} → "
                  f"сеть {psnr(vo[..., crop, crop], vy[..., crop, crop]):.2f} дБ", flush=True)
    with torch.no_grad():
        vo = net(vx)
    gain = psnr(vo[..., crop, crop], vy[..., crop, crop]) - psnr(vx[..., crop, crop], vy[..., crop, crop])
    write_kt(net, f"Обучено на {len(train_imgs)} фото (BSDS500), {iters} итераций; на проверке +{gain:.2f} дБ PSNR.")
    print(f"готово: +{gain:.2f} дБ, записано в {OUT_KT}")


if __name__ == "__main__":
    main()
