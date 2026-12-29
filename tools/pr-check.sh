#!/usr/bin/env bash
# Checks only the lines a pull request adds, so it stays fast:
#  - no secrets or credentials (keys, tokens, passwords, signing files)
#  - no real pilot or customer company names. The names live only in the PILOT_NAMES secret, one per line, never in the repo.
# Usage: tools/pr-check.sh <base-commit>
set -u
base=$1; fail=0
added=$(git diff --unified=0 --no-color "$base"...HEAD -- . ':(exclude)tools/pr-check.sh' | grep -E '^\+' | grep -vE '^\+\+\+ ')
files=$(git diff --name-only --diff-filter=A "$base"...HEAD)

# Signing keys and credential files must never be committed.
for f in $files; do
  case "$f" in
    *.jks|*.keystore|*.p12|*.pfx|*.pem|*.key|*.mobileprovision|*google-services.json|*GoogleService-Info.plist|.env|*/.env|*.env.local)
      echo "::error file=$f::Signing keys and credential files belong in repository secrets, not in the code."; fail=1 ;;
  esac
done

# Common secret shapes. Test files that need a fake value can write it as an obvious placeholder (e.g. "example-not-a-secret").
patterns=(
  '-----BEGIN [A-Z ]*PRIVATE KEY-----'
  'AKIA[0-9A-Z]{16}'
  'gh[pousr]_[A-Za-z0-9]{36,}'
  'github_pat_[A-Za-z0-9_]{40,}'
  'AIza[0-9A-Za-z_-]{35}'
  'xox[abprs]-[A-Za-z0-9-]{10,}'
  'sk-ant-[A-Za-z0-9_-]{20,}'
  'sk_live_[A-Za-z0-9]{16,}'
  '(client_secret|api_key|apikey|secret_key|password|passwd)["'"'"']?[[:space:]]*[:=][[:space:]]*["'"'"'][^"'"'"'$\{[:space:]]{8,}["'"'"']'
)
for p in "${patterns[@]}"; do
  hits=$(printf '%s\n' "$added" | grep -E -i -- "$p" | grep -v -i 'example-not-a-secret' | head -3)
  if [ -n "$hits" ]; then echo "::error::A secret or credential appears to be added (pattern: $p). Move it to repository secrets."; fail=1; fi
done

# Real pilot or customer company names (case-insensitive, whole words). Matches are reported without repeating the name.
if [ -n "${PILOT_NAMES:-}" ]; then
  while IFS= read -r name; do
    name=$(printf '%s' "$name" | tr -d '\r' | sed 's/^ *//; s/ *$//'); [ -z "$name" ] && continue
    if printf '%s\n' "$added" | grep -q -i -w -F -- "$name"; then echo "::error::A real pilot or customer company name was added. Use a made-up name (e.g. Bid Desk, Northwind) instead."; fail=1; fi
  done <<< "$PILOT_NAMES"
else
  echo "::notice::PILOT_NAMES isn't set, so customer names weren't checked."
fi

[ $fail = 0 ] && echo "No secrets or customer names in this change."
exit $fail
