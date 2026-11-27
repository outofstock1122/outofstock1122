"""Wraps user-visible Kotlin string literals with tr(), converting templates to %N$s placeholders."""
import re, sys, json

SKIP_CTX = ('to', 'navigate(', 'route = ', 'composable(', 'Regex(', 'import ', 'package ', 'const val', 'getSharedPreferences', 'Intent(', 'launch(', 'tr(',
            'MediaType', 'CreateDocument(', 'arrayOf("*', 'qualifiers', 'Uri.parse', 'putExtra', 'getString(', 'Log.', 'parse(', 'DateTimeFormatter.ofPattern', 'enqueueUnique', 'PeriodicWork', 'cancelUniqueWork', 'createFile(', 'startsWith(', 'endsWith(', 'substringAfter', 'replace(', 'contains(')
keys = set()

def has_letters(s): return re.search(r'[A-Za-z]', s) is not None

def is_ui(text_chunks):
    t = ''.join(text_chunks)
    if not has_letters(t): return False
    if ' ' not in t and not re.search(r'[A-Z]', t): return False   # lowercase keys/routes
    if re.fullmatch(r'[A-Z0-9_]+', t): return False                 # ENUM-like
    if re.search(r'[a-z]\.[a-z]', t) and ' ' not in t: return False # package names, file names
    if t.startswith('%') or '://' in t: return False
    return True

def transform(src, i=0, end_char=None):
    """Transforms code from i until end_char (for ${...} expressions). Returns (out, new_i)."""
    out = []; depth = 0
    n = len(src)
    while i < n:
        c = src[i]
        if end_char == '}' and c == '}' and depth == 0:
            return ''.join(out), i
        if c == '{': depth += 1
        if c == '}': depth -= 1
        if src.startswith('//', i):
            j = src.find('\n', i); j = n if j < 0 else j
            out.append(src[i:j]); i = j; continue
        if src.startswith('/*', i):
            j = src.find('*/', i) + 2; out.append(src[i:j]); i = j; continue
        if src.startswith('"""', i):
            j = src.find('"""', i + 3) + 3
            while j < n and src[j] == '"': j += 1
            out.append(src[i:j]); i = j; continue
        if c == "'":
            m = re.match(r"'(\\.|[^\\'])+'", src[i:])
            if m: out.append(m.group(0)); i += len(m.group(0)); continue
        if c == '"':
            lit, j = parse_string(src, i)
            out.append(lit); i = j; continue
        out.append(c); i += 1
    return ''.join(out), i

def parse_string(src, i):
    """src[i] == '"'. Returns (replacement, index after closing quote)."""
    start = i; i += 1
    chunks = []; args = []; cur = []
    raw_parts = []
    while True:
        c = src[i]
        if c == '\\':
            cur.append(src[i:i+2]); i += 2; continue
        if c == '"': i += 1; break
        if c == '$' and i + 1 < len(src) and src[i+1] == '{':
            chunks.append(''.join(cur)); cur = []
            expr, j = transform(src, i + 2, '}')
            args.append(expr.strip()); i = j + 1; continue
        if c == '$' and re.match(r'[A-Za-z_]', src[i+1]):
            m = re.match(r'[A-Za-z_][A-Za-z0-9_]*', src[i+1:])
            chunks.append(''.join(cur)); cur = []
            args.append(m.group(0)); i += 1 + len(m.group(0)); continue
        cur.append(c); i += 1
    chunks.append(''.join(cur))
    original = src[start:i]
    line_start = src.rfind('\n', 0, start) + 1
    ctx = src[line_start:start]
    imm = ctx.rstrip()
    if any(imm.endswith(k) for k in SKIP_CTX) or 'import ' in ctx or 'package ' in ctx or 'const val' in ctx or ctx.lstrip().startswith('@') or not is_ui(chunks):
        # still transform nested expressions
        if args:
            rebuilt = '"'; ai = 0
            for k, ch in enumerate(chunks):
                rebuilt += ch
                if k < len(args): rebuilt += '${' + args[k] + '}'
            return rebuilt + '"', i
        return original, i
    if args:
        tmpl = ''
        for k, ch in enumerate(chunks):
            tmpl += ch.replace('%', '%%')
            if k < len(args): tmpl += '%' + str(k + 1) + '\\$s'
        keys.add(tmpl.replace('\\$', '$'))
        return 'tr("' + tmpl + '", ' + ', '.join(args) + ')', i
    keys.add(''.join(chunks))
    return 'tr(' + original + ')', i

for path in sys.argv[1:]:
    src = open(path).read()
    out, _ = transform(src)
    if out != src:
        if 'import am.myfinance.core.i18n.tr' not in out:
            out = re.sub(r'(\npackage [^\n]+\n)', r'\1\nimport am.myfinance.core.i18n.tr\n', out, count=1)
        open(path, 'w').write(out)
json.dump(sorted(keys), open('/tmp/claude-0/-home-user-outofstock1122/f8ac8e3e-fb2d-50cd-8761-ae373bf16cbf/scratchpad/i18n/keys2.json', 'w'), ensure_ascii=False, indent=0)
print(len(keys))
