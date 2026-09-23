#!/usr/bin/env bash
#
# Pre-push gate: catches the Dagger/MissingBinding failure class locally, before CI.
#
# The failure that cost five CI round-trips (runs #17–#20) was a @HiltViewModel whose
# constructor lost its @Inject annotation. The Kotlin compiler is happy, but the Hilt code
# generator fails — and this machine has no Android SDK, so the only place it *could* be
# caught was a four-minute GitHub Actions run. This script greps for exactly that pattern.
#
# One-time setup (already done if scripts/install-hooks.sh ran):
#   git config core.hooksPath .githooks
#
# Scope and limits (read this before "improving" it):
#  - It is a heuristic, not a compiler. It cannot verify constructor-parameter types are
#    themselves injectable; it catches the specific annotation-pairing mistakes that bit us.
#  - Exit 1 blocks the push. Bypass with `git push --no-verify` when you know better.

set -uo pipefail

fail=0

# Collect only the Kotlin files the push would actually change, so an old violation elsewhere
# cannot block an unrelated push. Falls back to all Kotlin files on a manual run.
mapfile -t changed < <(git diff --name-only --diff-filter=ACMR @{push}..HEAD -- '*.kt' 2>/dev/null)
if [ ${#changed[@]} -eq 0 ]; then
  mapfile -t changed < <(find app/src/main -name '*.kt')
fi

check_classic_injection() {
  local file="$1"
  # @HiltViewModel / @HiltWorker classes must expose an @Inject constructor.
  if grep -q "@HiltViewModel\|@HiltWorker" "$file" && ! grep -q "@Inject" "$file"; then
    echo "✗ $file: @HiltViewModel/@HiltWorker without any @Inject constructor — Dagger MissingBinding at hiltJavaCompile time."
    fail=1
  fi
}

# Rule 1: every @HiltViewModel needs an @Inject constructor in the same file.
for f in "${changed[@]}"; do
  [ -f "$f" ] || continue
  if grep -q "@HiltViewModel" "$f" && ! grep -q "@Inject" "$f"; then
    echo "✗ $f: @HiltViewModel class has no @Inject constructor in this file."
    fail=1
  fi
done

# Rule 2: constructor parameters whose types are app classes must be bound somewhere.
# Build the set of bindable types: classes with @Inject constructors, plus every @Provides/@Binds
# return type (matched as "): Type" so multi-line signatures and annotated params still match).
types_with_inject=$(grep -rhoE "class [A-Za-z0-9_]+ @Inject constructor" app/src/main --include="*.kt" | awk '{print $2}' | sort -u)
provides_types=$(grep -rhoE "\): *[A-Za-z0-9_.]+" app/src/main/kotlin/com/smartstudy/app/di 2>/dev/null | sed -E 's/^\): *//' | awk -F. '{print $NF}' | sort -u)

check_param_bindings() {
  local f="$1"
  # Pull "name: Type" pairs out of @Inject constructor signatures (multi-line aware via tr).
  local sig
  sig=$(tr '\n' ' ' < "$f" | grep -oE "@Inject constructor\([^)]*\)" || true)
  [ -n "$sig" ] || return 0
  local params
  params=$(printf '%s' "$sig" | grep -oE "[a-zA-Z_]+:\s*[A-Za-z0-9_.<>?, ]+" | sed -E 's/[a-zA-Z_]+:\s*//')
  while IFS= read -r p; do
    [ -n "$p" ] || continue
    local t
    t=$(printf '%s' "$p" | sed -E 's/[<,].*//; s/^ *//; s/ *$//')
    t="${t##*.}" # strip package prefixes down to the simple name
    case "$t" in
      String|Int|Long|Boolean|Float|Double|Context|Uri) continue ;;
    esac
    # Known-good prefixes: framework and library types the graph binds elsewhere or that are
    # generic wrappers. This list is intentionally small; add only with a comment.
    case "$t" in
      Lazy|Provider|dagger.Lazy|javax.inject.Provider|ZoneId|Json|OkHttpClient|Retrofit) continue ;;
    esac
    if ! printf '%s\n%s' "$types_with_inject" "$provides_types" | grep -qx "$t"; then
      echo "✗ $f: constructor param '$t' has no @Inject constructor and no @Provides/@Binds binding found — likely MissingBinding."
      fail=1
    fi
  done <<< "$params"
}

for f in "${changed[@]}"; do
  [ -f "$f" ] || continue
  check_classic_injection "$f"
  check_param_bindings "$f"
done

# Rule 3: string resources must not contain "\\'" (escaped backslash + bare apostrophe).
# aapt reads that pair as a completed backslash escape followed by a bare quote and dies with
# "Invalid unicode escape sequence" at mergeResources — values-fr cost CI run #26 this way.
# The correct escape for an apostrophe is a single backslash: \'
mapfile -t changed_res < <(git diff --name-only --diff-filter=ACMR @{push}..HEAD -- 'app/src/main/res/*strings.xml' 2>/dev/null)
if [ ${#changed_res[@]} -eq 0 ]; then
  mapfile -t changed_res < <(find app/src/main/res -name strings.xml)
fi
for f in "${changed_res[@]}"; do
  [ -f "$f" ] || continue
  if grep -qF "\\\\'" "$f"; then
    echo "✗ $f: double backslash before an apostrophe - aapt fails with 'Invalid unicode escape sequence'. Use a single backslash before the apostrophe."
    fail=1
  fi
done

# Rule 4: single-word capitalized identifiers used in code must resolve to an import, a
# declaration in the same file, or a member of a package (dotted reference). Run #29 failed on
# exactly this (remember/FontWeight/ErrorOutline without imports); comments, strings and fully
# qualified names are excluded before matching, which the old grep could not do.
mapfile -t changed_kt < <(git diff --name-only --diff-filter=ACMR @{push}..HEAD -- '*.kt' 2>/dev/null)
if [ ${#changed_kt[@]} -eq 0 ]; then
  mapfile -t changed_kt < <(find app core server -name '*.kt' -not -path '*/build/*')
fi
python3 - "${changed_kt[@]}" <<'PYEOF'
import re, sys, glob

# Same-package declarations never need imports. Build a package -> names index once.
decls_in_package = {}
def declared_names(src):
    names = set()
    for m in re.finditer(r'\b(?:class|interface|object|enum class|data class|sealed class|sealed interface|typealias)\s+`?([A-Za-z_][A-Za-z0-9_]*)', src):
        names.add(m.group(1))
    # top-level and member functions/properties (any visibility, incl. suspend/const)
    for m in re.finditer(r'\b(?:fun|val|var)\s+`?([A-Za-z_][A-Za-z0-9_]*)', src):
        names.add(m.group(1))
    # enum entries and object members: capitalized identifiers at start of a declaration line
    for m in re.finditer(r'^\s{4,8}([A-Z][A-Za-z0-9_]{2,})(\s*[(,:\s=]|$)', src, flags=re.M):
        names.add(m.group(1))
    return names

all_files = [p for p in glob.glob('app/src/**/*.kt', recursive=True)
           + glob.glob('core/*/src/**/*.kt', recursive=True)
           + glob.glob('server/src/**/*.kt', recursive=True) if '/build/' not in p]
package_of = {}
decls_by_package = {}
for p in all_files:
    try:
        s = open(p, encoding='utf-8').read()
    except OSError:
        continue
    m = re.match(r'\s*package\s+([\w.]+)', s)
    pkg = m.group(1) if m else ''
    package_of[p] = pkg
    decls_by_package.setdefault(pkg, set()).update(declared_names(s))

# kotlin.*, kotlin.collections.*, kotlin.text.*, kotlin.js.* and java.lang are auto-imported.
auto_imported = {
    'String', 'Int', 'Long', 'Boolean', 'Double', 'Float', 'Char', 'Byte', 'Short',
    'List', 'Map', 'Set', 'Pair', 'Triple', 'MutableList', 'MutableMap', 'MutableSet',
    'Sequence', 'Result', 'Comparable', 'Iterable', 'Collection', 'MutableCollection',
    'Array', 'BooleanArray', 'ByteArray', 'IntArray', 'LongArray', 'ShortArray', 'CharArray',
    'Nothing', 'Any', 'Unit', 'Charsets', 'Throwable', 'Exception', 'Error', 'RuntimeException',
    'IllegalArgumentException', 'IllegalStateException', 'NoClassDefFoundError', 'NullPointerException',
    'System', 'Math', 'Thread', 'Runnable', 'StringBuilder', 'ArrayList', 'LinkedHashMap',
    'LinkedHashSet', 'HashMap', 'HashSet', 'RegexOption', 'Lazy', 'Enum', 'Comparable',
    'Number', 'Comparable', 'AutoCloseable', 'Iterable', 'Character', 'Class', 'Object',
    'Deprecated', 'Override', 'Suppress', 'JvmStatic', 'JvmOverloads', 'JvmInline', 'Volatile',
    'Transient', 'SafeVarargs', 'Repeatable', 'Retention', 'Target', 'MustBeDocumented',
    'Regex', 'ArrayDeque', 'UByte', 'UShort', 'UInt', 'ULong',
}

fail = 0
for path in sys.argv[1:]:
    try:
        src = open(path, encoding='utf-8').read()
    except OSError:
        continue
    # strip block comments, line comments and string templates (kept crude; false negatives fine)
    code = re.sub(r'/\*.*?\*/', ' ', src, flags=re.S)
    code = re.sub(r'//[^\n]*', ' ', code)
    # collapse \${...} template expressions (repeat for nesting) BEFORE quote-stripping,
    # otherwise inner quotes leak identifiers like if/else branches into the code stream
    while True:
        collapsed = re.sub(r'\$\{[^{}]*\}', 'X', code)
        if collapsed == code:
            break
        code = collapsed
    code = re.sub(r'""".*?"""', ' ', code, flags=re.S)
    code = re.sub(r'"(?:\\.|[^"\\\n])*"', ' ', code)

    imports = set()
    star_packages = set()
    for m in re.finditer(r'^import\s+([\w.*]+)', code, flags=re.M):
        spec = m.group(1)
        if spec.endswith('.*'):
            star_packages.add(spec[:-2])
        else:
            imports.add(spec.split('.')[-1])
    pkg = package_of.get(path, '')
    siblings = decls_by_package.get(pkg, set())
    declared = declared_names(src)
    # star imports pull every declaration of the target package into scope
    for sp in star_packages:
        imports |= decls_by_package.get(sp, set())
    known = imports | declared | siblings | auto_imported

    # Compose/library helpers that ALWAYS need an import (lowercase, so the capitalized
    # heuristic cannot see them). remember-without-import is the exact run #29 failure.
    needs_import_lower = {
        'remember', 'rememberSaveable', 'mutableStateOf', 'mutableIntStateOf',
        'mutableFloatStateOf', 'mutableLongStateOf', 'rememberInfiniteTransition',
        'rememberNavController', 'rememberLazyListState', 'rememberScrollState',
        'rememberDatePickerState', 'rememberCoroutineScope', 'collectAsState',
        'collectAsStateWithLifecycle', 'hiltViewModel', 'stringResource', 'pluralStringResource',
        'painterResource', 'animateFloatAsState', 'animateColorAsState', 'animateDpAsState',
        'animateContentSize', 'derivedStateOf', 'snapshotFlow',
    }
    lower_known = imports | declared | siblings

    for m in re.finditer(r'(?<![.\w`])([A-Z][A-Za-z0-9_]{2,})(?!\w)', code):
        name = m.group(1)
        if name in known:
            continue
        if re.fullmatch(r'[A-Z0-9_]+', name):
            continue
        start = m.start()
        if start > 0 and code[start-1] == '@':
            continue
        print(f"FAIL {path}: '{name}' used but not imported or declared (likely compile error).", file=sys.stderr)
        fail = 1

    for m in re.finditer(r'(?<![.\w`])([a-z_][a-z0-9_]*)\s*[({]', code):
        name = m.group(1)
        if name in needs_import_lower and name not in lower_known:
            print(f"FAIL {path}: '{name}' used but not imported (likely compile error).", file=sys.stderr)
            fail = 1
sys.exit(1 if fail else 0)
PYEOF
if [ $? -ne 0 ]; then fail=1; fi

if [ "$fail" -eq 0 ]; then
  echo "✓ Hilt binding sanity check passed (${#changed[@]} files)."
fi
exit "$fail"
