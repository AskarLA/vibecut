# Ищет русские строки интерфейса без английского перевода в app/src/main/assets/i18n/en.json.
# Запуск: python scripts/i18n_missing.py  — печатает строки, которые нужно добавить в словарь
# (ключ — русский текст как в коде, места ${...} записываются как {0}, {1}…; null — «не переводить»).
import os, re, json, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..', 'app', 'src', 'main', 'java', 'com', 'vibecut', 'app')
DICT = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'i18n', 'en.json')
CYR = re.compile('[А-Яа-яЁё]')
SKIP_LINE = re.compile(r'Log\.[deiwv]\(|Diagnostics\.log\(|Regex\(|^\s*//|^\s*\*|^\s*/\*\*')

def literals(src):
    """Возвращает список (строка-шаблон) из обычных "..." литералов, склеивая конкатенации."""
    i, n = 0, len(src)
    out = []
    pending = None  # (text, end_index)
    while i < n:
        c = src[i]
        if src.startswith('//', i):
            j = src.find('\n', i); i = n if j < 0 else j; continue
        if src.startswith('/*', i):
            j = src.find('*/', i); i = n if j < 0 else j + 2; continue
        if src.startswith('"""', i):
            j = src.find('"""', i + 3); i = n if j < 0 else j + 3; continue
        if c == "'":
            # символьный литерал
            j = i + 1
            if j < n and src[j] == '\\': j += 2
            else: j += 1
            i = j + 1 if j < n and src[j] == "'" else i + 1
            continue
        if c == '"':
            start = i
            i += 1
            parts, idx = [], 0
            buf = ''
            while i < n and src[i] != '"':
                ch = src[i]
                if ch == '\\':
                    esc = src[i + 1]
                    buf += {'n': '\n', 't': '\t', '"': '"', '\\': '\\', '$': '$', "'": "'"}.get(esc, '\\' + esc)
                    if esc == 'u':
                        buf = buf[:-2] + chr(int(src[i + 2:i + 6], 16)); i += 6; continue
                    i += 2; continue
                if ch == '$' and i + 1 < n and src[i + 1] == '{':
                    depth, j = 1, i + 2
                    while j < n and depth:
                        if src[j] == '{': depth += 1
                        elif src[j] == '}': depth -= 1
                        elif src[j] == '"':  # вложенная строка внутри ${}
                            j += 1
                            while j < n and src[j] != '"':
                                j += 2 if src[j] == '\\' else 1
                        j += 1
                    buf += '\x00'; i = j; continue
                if ch == '$' and i + 1 < n and (src[i + 1].isalpha() or src[i + 1] == '_'):
                    j = i + 1
                    while j < n and (src[j].isalnum() or src[j] == '_' or (src[j] == '.' and j + 1 < n and src[j+1].isalpha() and False)):
                        j += 1
                    buf += '\x00'; i = j; continue
                buf += ch; i += 1
            i += 1
            line_start = src.rfind('\n', 0, start) + 1
            line = src[line_start:src.find('\n', start) if src.find('\n', start) >= 0 else n]
            # склейка с предыдущим литералом через +
            if pending is not None and re.fullmatch(r'\s*\+\s*', src[pending[1]:start]):
                pending = (pending[0] + buf, i, pending[2])
            else:
                if pending is not None: out.append(pending)
                pending = (buf, i, line)
            continue
        i += 1
    if pending is not None: out.append(pending)
    return out

def to_key(s):
    k, out = 0, ''
    for ch in s:
        if ch == '\x00': out += '{%d}' % k; k += 1
        else: out += ch
    return out

res = {}
for dp, _, fs in os.walk(ROOT):
    for f in fs:
        if not f.endswith('.kt'): continue
        p = os.path.join(dp, f)
        rel = os.path.relpath(p, ROOT).replace('\\', '/')
        if rel in ('ai/LocalLlm.kt',): continue
        src = open(p, encoding='utf-8').read()
        for text, _, line in literals(src):
            if not CYR.search(text) or SKIP_LINE.search(line): continue
            key = to_key(text)
            res.setdefault(key, set()).add(rel)
d = json.load(open(DICT, encoding='utf-8'))
sys.stdout.reconfigure(encoding='utf-8')
# Слова для распознавания речи и поиска (не интерфейс) — пропускаем.
KW = {'model/AutoEmoji.kt', 'ai/MotionPrompt.kt', 'ai/Broll.kt', 'ai/CleanCut.kt', 'audio/Subtitles.kt', 'ai/Highlights.kt'}
miss = [k for k in sorted(res) if k not in d and not (set(res[k]) <= KW and re.match('[а-яё]', k) and len(k.split()) <= 3 and '{' not in k)
        and not set(res[k]) <= {'model/AutoEmoji.kt'}]
for k in miss: print(json.dumps(k, ensure_ascii=False), '  #', ', '.join(sorted(res[k])))
print(len(miss), 'без перевода')
