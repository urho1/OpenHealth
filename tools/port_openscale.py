"""Port openScale's scale drivers into Void OpenHealth.

Copies the driver layer, strips Compose UI, and maps R resources to os_-prefixed
copies so they don't clash with Gadgetbridge's. Re-run to pull upstream updates."""
import os, re, shutil, sys
OS = sys.argv[1]   # openScale android_app root
OH = sys.argv[2]   # openhealth repo root
SRC = OS + '/app/src/main/java/com/health/openscale/core'
DST = OH + '/app/src/main/java/com/health/openscale/core'
RES_OS = OS + '/app/src/main/res'
RES_OH = OH + '/app/src/main/res'

files = []
for sub in ['bluetooth', 'bluetooth/data', 'bluetooth/libs', 'bluetooth/scales']:
    for f in sorted(os.listdir(f'{SRC}/{sub}')):
        if not f.endswith('.kt'): continue
        if f in ('ScaleFactory.kt', 'GattScaleAdapter.kt', 'BroadcastScaleAdapter.kt', 'SppScaleAdapter.kt',
                 'DebugGattHandler.kt'):
            continue
        files.append(f'{sub}/{f}')
files += ['data/Enums.kt', 'data/MeasurementType.kt', 'utils/ConverterUtils.kt', 'utils/LocaleUtils.kt']

def strip_block(text, start):
    """Remove from start through the matching closing brace of the first '{' (or a one-line '= expr')."""
    i = start
    depth = 0; seen = False
    n = len(text)
    while i < n:
        c = text[i]
        if c == '{':
            depth += 1; seen = True
        elif c == '}':
            depth -= 1
            if seen and depth == 0:
                return text[:start] + text[i+1:]
        elif c == '\n' and not seen:
            # expression body "fun x() = ..." on one line
            line = text[start:i]
            if re.search(r'\)\s*(:\s*[\w<>?, ]+)?\s*=\s*\S', line):
                return text[:start] + text[i:]
        i += 1
    return text

def strip_composables(t):
    """Remove every @Composable function; drop the annotation where it is only a type modifier."""
    for _ in range(500):
        m = re.search(r'@Composable\b', t)
        if not m: break
        line_start = t.rfind('\n', 0, m.start()) + 1
        after = t[m.end():m.end() + 400]
        f = re.match(r'(?:\s*@[\w.()"=, ]+)*\s*(?:(?:override|open|private|internal|protected|public|inline)\s+)*fun\b', after)
        prefix = t[line_start:m.start()]
        if f and re.fullmatch(r'[ \t]*(?:(?:override|open|private|internal|protected|public)\s+)*', prefix):
            before = len(t)
            t = strip_block(t, line_start)
            if len(t) == before:
                t = t[:m.start()] + t[m.end():]
        else:
            t = t[:m.start()] + t[m.end():]
    return t

def strip_named_fun(t, name):
    m = re.search(r'(?m)^[ \t]*(?:suspend\s+)?fun\s+' + name + r'\b', t)
    if m: t = strip_block(t, m.start())
    return t

res_refs = set()
def map_r(t):
    def rep(m):
        kind, name = m.group(1), m.group(2)
        res_refs.add((kind, name))
        return f'R.{kind}.os_{name}'
    return re.sub(r'\bR\.(string|drawable|plurals|array)\.([A-Za-z0-9_]+)', rep, t)

if os.path.exists(DST): shutil.rmtree(DST)
for rel in files:
    t = open(f'{SRC}/{rel}', encoding='utf-8').read()
    t = re.sub(r'(?m)^import androidx\.compose\..*\n', '', t)
    t = t.replace('import com.health.openscale.R\n', 'import nodomain.freeyourgadget.gadgetbridge.R\n')
    t = t.replace('com.health.openscale.R.', 'nodomain.freeyourgadget.gadgetbridge.R.')
    t = strip_composables(t)
    t = re.sub(r'\bImageVector\b', 'Any', t)
    t = re.sub(r'\bIcons\.(?:AutoMirrored\.)?(?:Filled|Outlined|Rounded|Default|TwoTone|Sharp)\.\w+', 'Unit', t)
    if rel.endswith('ScaleMeasurement.kt'):
        t = strip_named_fun(t, 'toStored')
        t = strip_named_fun(t, 'fromStored')
        t = re.sub(r'(?m)^import com\.health\.openscale\.core\.model\..*\n', '', t)
    if rel.endswith('ModernScaleAdapter.kt'):
        # keep only the tuning types; the adapter itself is replaced by OhScaleSession
        cut = t.find('class FacadeDriverSettings')
        t = t[:cut]
        t = re.sub(r'(?m)^import com\.health\.openscale\.core\.(facade|data\.User|bluetooth\.ScaleCommunicator)\b.*\n', '', t)
    if rel.endswith('ScaleCommunicator.kt'):
        cut = t.find('interface ScaleCommunicator')
        t = t[:cut]
    if rel.endswith('MeasurementType.kt'):
        t = re.sub(r'(?m)^import androidx\.room\..*\n', '', t)
        i = t.find('@Entity(')
        if i >= 0:
            depth = 0
            for k in range(i + 7, len(t)):
                if t[k] == '(': depth += 1
                elif t[k] == ')':
                    depth -= 1
                    if depth == 0:
                        t = t[:i] + t[k+1:]; break
        t = re.sub(r'@PrimaryKey\([^)]*\)\s*', '', t)
        t = re.sub(r'@(Ignore|PrimaryKey)\b\s*', '', t)
    if rel.endswith('Enums.kt'):
        t = re.sub(r'\bColor\((0x[0-9A-Fa-f]+)\)', r'\1.toInt()', t)
        t = re.sub(r'(\)\s*:\s*)Color\b', r'\1Int', t)
    if rel.endswith('ScaleMeasurement.kt'):
        t = re.sub(r'(?m)^import com\.health\.openscale\.core\.data\.MeasurementValue\n', '', t)
    t = map_r(t)
    out = f'{DST}/{rel}'
    os.makedirs(os.path.dirname(out), exist_ok=True)
    open(out, 'w', encoding='utf-8').write(
        '// Ported from openScale (GPLv3, https://github.com/oliexdev/openScale) for Void OpenHealth.\n'
        '// Generated by tools/port_openscale.py – edit the script, not this file.\n' + t)

# ScannedDeviceInfo lives in openScale's BleScanner.kt
bs = open(f'{SRC}/service/BleScanner.kt', encoding='utf-8').read()
m = re.search(r'data class ScannedDeviceInfo\((.*?)\n\)', bs, re.S)
os.makedirs(f'{DST}/service', exist_ok=True)
open(f'{DST}/service/ScannedDeviceInfo.kt', 'w').write(
    '// Ported from openScale (GPLv3) for Void OpenHealth.\npackage com.health.openscale.core.service\n\n'
    'import android.util.SparseArray\nimport java.util.UUID\n\n' + m.group(0) + '\n')

# Resources: strings (default + sv) and drawables, renamed with os_ prefix
def copy_strings(folder):
    p = f'{RES_OS}/{folder}/strings.xml'
    if not os.path.exists(p): return
    x = open(p, encoding='utf-8').read()
    out = []
    for kind, name in sorted(res_refs):
        if kind == 'string':
            m = re.search(r'<string name="%s"[^>]*>.*?</string>' % re.escape(name), x, re.S)
            if m: out.append(m.group(0).replace(f'name="{name}"', f'name="os_{name}"'))
        elif kind in ('plurals', 'array'):
            tag = 'plurals' if kind == 'plurals' else 'string-array'
            m = re.search(r'<%s name="%s"[^>]*>.*?</%s>' % (tag, re.escape(name), tag), x, re.S)
            if m: out.append(m.group(0).replace(f'name="{name}"', f'name="os_{name}"'))
    os.makedirs(f'{RES_OH}/{folder}', exist_ok=True)
    open(f'{RES_OH}/{folder}/openscale_strings.xml', 'w', encoding='utf-8').write(
        '<?xml version="1.0" encoding="utf-8"?>\n<!-- Ported from openScale (GPLv3) -->\n'
        '<resources xmlns:tools="http://schemas.android.com/tools" tools:ignore="MissingTranslation,ExtraTranslation">\n    '
        + '\n    '.join(out) + '\n</resources>\n')
    return len(out)
os.makedirs(f'{DST}/utils', exist_ok=True)
open(f'{DST}/utils/LogManager.kt', 'w').write('''// Void OpenHealth: openScale's LogManager, backed by the app's own logging.
package com.health.openscale.core.utils

import org.slf4j.LoggerFactory

object LogManager {
    private fun log(tag: String?) = LoggerFactory.getLogger("openScale." + (tag ?: "?"))
    fun d(tag: String?, msg: String) = log(tag).debug(msg)
    fun i(tag: String?, msg: String) = log(tag).info(msg)
    fun w(tag: String?, msg: String, t: Throwable? = null) = log(tag).warn(msg, t)
    fun e(tag: String?, msg: String, t: Throwable? = null) = log(tag).error(msg, t)
    fun v(tag: String?, msg: String) = log(tag).trace(msg)
}
''')
fac = open(f'{SRC}/bluetooth/ScaleFactory.kt', encoding='utf-8').read()
body = re.search(r'createHandlers\(\): List<ScaleDeviceHandler> = listOf\((.*?)\n        \)', fac, re.S).group(1)
body = '\n'.join(l for l in body.split('\n') if 'DebugGattHandler' not in l)
open(f'{DST}/bluetooth/OhScaleHandlers.kt', 'w').write(
    '// Void OpenHealth: every scale driver openScale ships, in its matching order.\n'
    '// Generated by tools/port_openscale.py from openScale ScaleFactory.\n'
    'package com.health.openscale.core.bluetooth\n\nimport com.health.openscale.core.bluetooth.scales.*\n\n'
    'object OhScaleHandlers {\n    fun create(): List<ScaleDeviceHandler> = listOf(' + body + '\n    )\n}\n')
print('strings', copy_strings('values'), copy_strings('values-sv'))
nd = 0
for kind, name in res_refs:
    if kind != 'drawable': continue
    for d in os.listdir(RES_OS):
        if not d.startswith('drawable'): continue
        for ext in ('.xml', '.png', '.webp'):
            p = f'{RES_OS}/{d}/{name}{ext}'
            if os.path.exists(p):
                os.makedirs(f'{RES_OH}/{d}', exist_ok=True)
                shutil.copy(p, f'{RES_OH}/{d}/os_{name}{ext}'); nd += 1
print('drawables', nd, 'files', len(files))
missing = [n for k, n in res_refs if k == 'string' and f'"os_{n}"' not in open(f'{RES_OH}/values/openscale_strings.xml').read()]
print('missing strings', missing[:20])
