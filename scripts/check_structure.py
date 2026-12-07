#!/usr/bin/env python3
"""静态一致性自查：只报告，不拦截构建（加 --strict 才返回非零）。"""
import re, sys, pathlib

root = pathlib.Path(__file__).resolve().parent.parent
strict = '--strict' in sys.argv
problems = []
notes = []

def read(p):
    return (root / p).read_text(encoding='utf-8')

cfg = read('src/io/github/vivibibi30/hyperpguard/Config.java')
manifest = read('AndroidManifest.xml')
main = read('src/io/github/vivibibi30/hyperpguard/MainActivity.java')
scope = read('META-INF/xposed/scope.list')

# 1) 版本号一致
ver = re.search(r'VERSION\s*=\s*"([^"]+)"', cfg)
man_ver = re.search(r'versionName="([^"]+)"', manifest)
if ver and man_ver and ver.group(1) != man_ver.group(1):
    problems.append(f'Config.VERSION={ver.group(1)} 与 AndroidManifest versionName={man_ver.group(1)} 不一致')

# 2) 免责声明两份一致
a = read('DISCLAIMER.txt')
b = read('assets/DISCLAIMER.txt') if (root / 'assets/DISCLAIMER.txt').exists() else ''
if a != b:
    problems.append('DISCLAIMER.txt 与 assets/DISCLAIMER.txt 不一致（应用内显示的是 assets 那份）')

# 3) scope.list 里的包都能在界面里找到
for pkg in [l.strip() for l in scope.splitlines() if l.strip()]:
    if f'"{pkg}"' not in main:
        problems.append(f'scope.list 里的 {pkg} 在 MainActivity 的 GROUPS 中没有对应条目')

# 4) 分组开关都在界面里用到
groups = re.findall(r'String (K_G_[A-Z0-9_]+)\s*=\s*"([^"]+)"', cfg)
for name, key in groups:
    if f'Config.{name}' not in main:
        problems.append(f'Config.{name}（{key}）没有在 MainActivity 中使用')

# 5) scope.list 内容提示
pkgs = [l for l in scope.splitlines() if l.strip()]
notes.append(f'scope.list 共 {len(pkgs)} 个包，Config 分组 {len(groups)} 个')

# 6) 默认值只有一个来源：Config.DEFAULTS
#
# 默认值曾经分两处写：MainActivity 的 Item 写一份，HookEntry 的 Config.on(key, 默认值)
# 写一份。1.6.12 把搜狗剪贴板的界面默认值改成关闭时漏改 hook 侧，界面显示「关」而
# 实际仍在拦截。现在两边都取 Config.def(key)，这里守住「不许再在调用点写字面量」。
defaults = dict(re.findall(r'DEFAULTS\.put\((K_[A-Z0-9_]+),\s*(true|false)\)', cfg))
src_dir = root / 'src' / 'io' / 'github' / 'vivibibi30' / 'hyperpguard'
sources = {p.name: p.read_text(encoding='utf-8') for p in src_dir.glob('*.java')}

literal_on = re.compile(r'Config\.on\((?:Config\.)?(K_[A-Z0-9_]+),\s*(?:true|false)\)')
literal_item = re.compile(r'new Item\([^;]*?Config\.(K_[A-Z0-9_]+),\s*(?:true|false)\)')
for name, text in sources.items():
    hits = [m.group(1) for m in literal_on.finditer(text)]
    if hits:
        problems.append(f'{name} 有 {len(hits)} 处 Config.on(key, true/false) 写了字面默认值'
                        f'（如 {hits[0]}）：改为 Config.on(key)，默认值登记到 Config.DEFAULTS')
    hits = [m.group(1) for m in literal_item.finditer(text)]
    if hits:
        problems.append(f'{name} 有 {len(hits)} 处 new Item(..., key, true/false) 写了字面默认值'
                        f'（如 {hits[0]}）：去掉该参数，Item 内部取 Config.def(key)')

referenced = set()
for text in sources.values():
    referenced.update(re.findall(r'Config\.(?:on|def)\(Config\.(K_[A-Z0-9_]+)\)', text))
referenced.update(re.findall(r'new Item\([^;]*?Config\.(K_[A-Z0-9_]+)\)', main))

for key in sorted(referenced - set(defaults)):
    problems.append(f'{key} 在用但没登记默认值（Config.DEFAULTS），未登记时按 false 处理')
for key in sorted(set(defaults) - referenced):
    problems.append(f'{key} 登记了默认值但没有任何地方使用')

notes.append(f'默认值表 {len(defaults)} 项')

# 7b) scope.list 里的包都要在 HookEntry 的 handlers 表里有处理函数
hook = read('src/io/github/vivibibi30/hyperpguard/HookEntry.java')
mapped = set(re.findall(r'm\.put\("([^"]+)"', hook))
for pkg in pkgs:
    if pkg not in mapped:
        problems.append(f'scope.list 里的 {pkg} 在 HookEntry.handlers 里没有处理函数')
for pkg in sorted(mapped - set(pkgs)):
    problems.append(f'HookEntry.handlers 里的 {pkg} 不在 scope.list 中')

# 8) 行数触发器：只提示，不判失败
#
# 行数不是拆分判据：纯常量表、纯查表、纯数据类行数再多也不拆（Config 的常量与
# DEFAULTS 必须同源）。这里只把超过 350 行的文件点出来，提醒盘一次职责。
TRIGGER = 350
big = sorted(((len(t.split('\n')), n) for n, t in sources.items()), reverse=True)
over = [f'{n} {c} 行' for c, n in big if c > TRIGGER]
if over:
    notes.append(f'超过 {TRIGGER} 行（触发器，不是拆分判据）：' + '、'.join(over))

# 7) I18n 文案键不重复
i18n = read('src/io/github/vivibibi30/hyperpguard/I18n.java')
seen_keys = {}
for m in re.finditer(r'EN\.put\("((?:[^"\\]|\\.)*)"', i18n):
    seen_keys[m.group(1)] = seen_keys.get(m.group(1), 0) + 1
for key, count in sorted(seen_keys.items()):
    if count > 1:
        problems.append(f'I18n 里「{key}」重复登记了 {count} 次，后者会覆盖前者')

# 9) 双语配对：GROUPS 里的中文串必须在 I18n 里有英文条目
#
# 文案存在两处：MainActivity.GROUPS 的中文字面量、I18n 的 EN.put(中文, 英文)。
# 只改中文 key 不同步 I18n 时不会报错，英文环境会静默回退成中文——2.1.3 前
# 因为这一点返工过一轮，所以在构建前守住。
start = main.index('private static final Group[] GROUPS')
end = main.index('\n    };', start)
group_body = main[start:end]
lits = set(re.findall(r'T\("((?:[^"\\]|\\.)*)"\)', group_body))
cn = sorted(x for x in lits if re.search(r'[\u4e00-\u9fff]', x))
missing = [x for x in cn if x not in seen_keys]
for x in missing:
    problems.append(f'GROUPS 的「{x}」在 I18n 里没有英文条目，英文环境会回退成中文')
notes.append(f'GROUPS 中文串 {len(cn)} 条，缺英文 {len(missing)} 条')

print('结构自查：')
for n in notes:
    print('  ·', n)
if problems:
    for p in problems:
        print('  !', p)
    print(f'\n发现 {len(problems)} 处可能需要确认的地方。')
    if strict:
        sys.exit(1)
else:
    print('  ✓ 没有发现不一致')
