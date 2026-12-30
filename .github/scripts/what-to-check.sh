#!/usr/bin/env bash
# Says which checks a push needs, as name=true or name=false, to save GitHub's minutes. Needs the whole history.
# On a branch: every part that differs from main, not only what was pushed last. On main: nothing, if it is exactly what
# a pull request brought in and that passed the same workflow. When in doubt, everything.
# Usage: what-to-check.sh <workflow file>
set -euo pipefail
workflow=$1
parts=(app server world container device)

answer() { for part in "${parts[@]}"; do [[ " $* " == *" $part "* ]] && echo "$part=true" || echo "$part=false"; done; }
passed() {
  gh api "repos/$GITHUB_REPOSITORY/actions/workflows/$workflow/runs?head_sha=$1&status=success" --jq .total_count 2>/dev/null || echo 0
}

if [[ "${GITHUB_REF_NAME:-}" == main ]]; then
  if merged=$(git rev-parse --verify --quiet 'HEAD^2') && git diff --quiet "$merged" HEAD && [[ "$(passed "$merged")" -gt 0 ]]; then
    answer
  else
    answer "${parts[@]}"
  fi
  exit
fi

base=$(git merge-base origin/main HEAD)
needed=()
while IFS= read -r file; do
  case "$file" in
    docs/*|*.md|.gitignore|.github/scripts/check-text*) ;;
    world/*) needed+=(world app device) ;;
    app/core/src/main/*) needed+=(app world device) ;;
    app/*) needed+=(app device) ;;
    # The app is tested against the real server, and its tests read the rides in scenarios/.
    server/*|library/*) needed+=(server container app) ;;
    scenarios/*) needed+=(server app) ;;
    compose.yaml|compose.caddy.yaml|Caddyfile|.env.example) needed+=(container) ;;
    *) needed=("${parts[@]}"); break ;;
  esac
done < <(git diff --name-only --no-renames "$base" HEAD)
answer "${needed[@]}"
