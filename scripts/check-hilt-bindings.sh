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

if [ "$fail" -eq 0 ]; then
  echo "✓ Hilt binding sanity check passed (${#changed[@]} files)."
fi
exit "$fail"
