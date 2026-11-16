"""
VibeCut на эмуляторе — в браузере по localhost.

Запуск:  python scripts/android_view.py   →  http://localhost:8010
Экран эмулятора обновляется несколько раз в секунду (adb screencap), клик мышью — нажатие,
перетаскивание — свайп, кнопки «Назад»/«Домой»/«Открыть VibeCut». Только для разработки.
"""
import http.server
import json
import os
import subprocess
import threading
import time

ADB = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
# Порт можно задать переменной PORT (так делает превью, если 8010 занят).
PORT = int(os.environ.get("PORT", "8010"))
APP = "com.vibecut.app/.MainActivity"

_frame = b""
_lock = threading.Lock()


def adb(*args, binary=False):
    r = subprocess.run([ADB, *args], capture_output=True)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


def grabber():
    # Снимок экрана в фоне: браузер всегда получает последний готовый кадр без ожидания.
    global _frame
    while True:
        png = adb("exec-out", "screencap", "-p", binary=True)
        if png.startswith(b"\x89PNG"):
            with _lock:
                _frame = png
        time.sleep(0.15)


PAGE = """<!doctype html><html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>VibeCut · эмулятор</title>
<style>
 :root{--bg:#0e0f0c;--fg:#f4f5f0;--lime:#b6ff3c;--card:#1b1c18}
 body{margin:0;background:var(--bg);color:var(--fg);font:14px system-ui;display:flex;flex-direction:column;align-items:center;gap:10px;padding:12px}
 #s{height:calc(100vh - 90px);max-width:100%;border-radius:18px;box-shadow:0 0 0 2px #2a2c26;cursor:pointer;user-select:none;-webkit-user-drag:none}
 .bar{display:flex;gap:8px;flex-wrap:wrap;justify-content:center}
 button{background:var(--card);color:var(--fg);border:0;border-radius:12px;padding:10px 16px;font-size:14px;cursor:pointer}
 button.main{background:var(--lime);color:#0e0f0c;font-weight:700}
 #st{color:#8b8d84;font-size:12px}
</style></head><body>
<div class="bar">
 <button class="main" onclick="act('launch')">Открыть VibeCut</button>
 <button onclick="act('back')">◀ Назад</button>
 <button onclick="act('home')">● Домой</button>
 <span id="st">клик — нажатие, перетаскивание — свайп</span>
</div>
<img id="s" alt="Экран эмулятора" draggable="false">
<script>
const img=document.getElementById('s'), st=document.getElementById('st');
let W=1080,H=2400, down=null;
function next(){const i=new Image(); i.onload=()=>{img.src=i.src; W=i.naturalWidth; H=i.naturalHeight; setTimeout(next,120)};
 i.onerror=()=>setTimeout(next,500); i.src='/frame?'+Date.now();}
next();
function pt(e){const r=img.getBoundingClientRect(); return [Math.round((e.clientX-r.left)/r.width*W), Math.round((e.clientY-r.top)/r.height*H)];}
img.addEventListener('mousedown',e=>{down={p:pt(e),t:Date.now()};});
img.addEventListener('mouseup',e=>{ if(!down) return; const p=pt(e), d=Math.hypot(p[0]-down.p[0],p[1]-down.p[1]);
 const dur=Math.max(80,Date.now()-down.t);
 if(d<15) post({type:'tap',x:p[0],y:p[1]}); else post({type:'swipe',x1:down.p[0],y1:down.p[1],x2:p[0],y2:p[1],ms:dur});
 down=null;});
function post(o){st.textContent='…'; fetch('/input',{method:'POST',body:JSON.stringify(o)}).then(()=>st.textContent='клик — нажатие, перетаскивание — свайп');}
function act(a){post({type:a});}
</script></body></html>"""


class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.path.startswith("/frame"):
            with _lock:
                body = _frame
            self.send_response(200 if body else 503)
            self.send_header("Content-Type", "image/png")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)
        else:
            body = PAGE.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(body)

    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        o = json.loads(self.rfile.read(n) or b"{}")
        t = o.get("type")
        if t == "tap":
            adb("shell", "input", "tap", str(int(o["x"])), str(int(o["y"])))
        elif t == "swipe":
            adb("shell", "input", "swipe", *[str(int(o[k])) for k in ("x1", "y1", "x2", "y2")], str(int(min(o.get("ms", 300), 3000))))
        elif t == "back":
            adb("shell", "input", "keyevent", "4")
        elif t == "home":
            adb("shell", "input", "keyevent", "3")
        elif t == "launch":
            adb("shell", "am", "start", "-n", APP)
        self.send_response(204)
        self.end_headers()


if __name__ == "__main__":
    threading.Thread(target=grabber, daemon=True).start()
    # Консоль Windows может быть в cp1252 — выводим только латиницу.
    print(f"VibeCut emulator view: http://localhost:{PORT}", flush=True)
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
