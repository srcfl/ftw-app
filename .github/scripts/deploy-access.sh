#!/usr/bin/env bash
# Who may deploy, and what: the first job of .github/workflows/deploy.yml.
#
# Passes only when the run is on main, at main's head, with at least one
# platform ticked, and everyone who started it (the actor, and whoever
# re-ran it) has admin on this repository and is a member
# of the srcfl organization. Anything it cannot check fails it.
#
# Membership. The job's token cannot see private organization memberships,
# so it asks the other way round: a person with write on this srcfl
# repository is either a member (or owner) of srcfl or an outside
# collaborator, and the repository lists its outside collaborators
# (collaborators?affiliation=outside). Not on that list means a member.
# If the runner's account holds a fine-grained token with the organization
# permission Members: read at
#   ${FTW_DEPLOY_HOME:-$HOME/.ftw/deploy}/github-org-read.token   (mode 600)
# the script asks srcfl directly instead (orgs/srcfl/members/<login>, 204).
# The token is optional; no token is ever printed.
#
# From the environment: GITHUB_REF, GITHUB_SHA, GITHUB_REPOSITORY,
# GITHUB_ACTOR, GITHUB_TRIGGERING_ACTOR, GH_TOKEN (the job's GITHUB_TOKEN),
# DEPLOY_IOS, DEPLOY_ANDROID, DEPLOY_WEBAPP ("true" or "false").
#
# DEPLOY_ACCESS_SELFTEST=1 runs the script against a stand-in for gh (no
# network): a member, an outside collaborator, a read role, API errors, and
# the token's 204 and 404.
set -euo pipefail

org=srcfl

# --- Self-test ----------------------------------------------------------------

if [[ -n ${DEPLOY_ACCESS_SELFTEST:-} ]]; then
  self=$(cd "$(dirname "$0")" && pwd)/$(basename "$0")
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  mkdir -p "$tmp/bin" "$tmp/home-token"
  # The stand-in answers from STUB_* variables; STUB_FAIL names a call that
  # fails as gh does on an HTTP error (a message, exit 1).
  cat >"$tmp/bin/gh" <<'STUB'
#!/usr/bin/env bash
args="$*"
case $args in
  *git/ref/heads/main*) echo "$STUB_HEAD" ;;
  *"/permission"*)
    [[ ${STUB_FAIL:-} != permission ]] || { echo "gh: Not Found (HTTP 404)" >&2; exit 1; }
    echo "$STUB_ROLE" ;;
  *affiliation=outside*)
    [[ ${STUB_FAIL:-} != outside ]] || { echo "gh: Resource not accessible by integration (HTTP 403)" >&2; exit 1; }
    [[ -z ${STUB_OUTSIDE:-} ]] || tr ' ' '\n' <<<"$STUB_OUTSIDE" ;;
  *"orgs/srcfl/members/"*)
    [[ $GH_TOKEN == org-token ]] || { echo "stub: wrong token for the membership call" >&2; exit 1; }
    printf 'HTTP/2.0 %s X\r\nContent-Type: text/plain\r\n\r\n' "$STUB_MEMBER"
    [[ $STUB_MEMBER == 204 ]] ;;
  *) echo "stub: unexpected gh $args" >&2; exit 2 ;;
esac
STUB
  chmod +x "$tmp/bin/gh"
  (umask 077; echo org-token >"$tmp/home-token/github-org-read.token")

  failures=0
  # check <name> <want: pass|fail> <expected text or ""> [VAR=value ...]
  check() {
    local name=$1 want=$2 text=$3 out rc
    shift 3
    out=$(env -i PATH="$tmp/bin:$PATH" HOME="$tmp" GITHUB_ACTIONS= \
      GITHUB_REF=refs/heads/main GITHUB_SHA=abc123 STUB_HEAD=abc123 GITHUB_REPOSITORY=srcfl/ftw-app \
      GITHUB_ACTOR=alice GH_TOKEN=job-token DEPLOY_IOS=true STUB_ROLE=admin STUB_MEMBER=204 \
      FTW_DEPLOY_HOME="$tmp/none" "$@" bash "$self" 2>&1) && rc=pass || rc=fail
    if [[ $rc == "$want" && ( -z $text || $out == *"$text"* ) ]]; then
      echo "ok    $name"
    else
      echo "FAIL  $name (wanted $want${text:+ with '$text'}, got $rc)"
      sed 's/^/      /' <<<"$out"
      failures=$((failures + 1))
    fi
  }
  check "member admin, no token"                 pass "member of srcfl (not an outside collaborator)"
  check "write role"                             fail "has 'write'" STUB_ROLE=write
  check "maintain role"                          fail "has 'maintain'" STUB_ROLE=maintain
  check "admin, others outside"                  pass "" STUB_ROLE=admin STUB_OUTSIDE="bob carol"
  check "outside collaborator with admin"        fail "outside collaborator" STUB_OUTSIDE="bob alice"
  check "read role"                              fail "has 'read'" STUB_ROLE=read
  check "triage role"                            fail "has 'triage'" STUB_ROLE=triage
  check "re-run by an outside collaborator"      fail "mallory is an outside collaborator" GITHUB_TRIGGERING_ACTOR=mallory STUB_OUTSIDE=mallory
  check "permission API error"                   fail "could not read alice's role" STUB_FAIL=permission
  check "outside-collaborator API error"         fail "could not list the outside collaborators" STUB_FAIL=outside
  check "not on main"                            fail "from main only" GITHUB_REF=refs/heads/x
  check "nothing ticked"                         fail "nothing ticked" DEPLOY_IOS=false
  check "behind main"                            fail "Start the deploy again" STUB_HEAD=def456
  check "token: member (204)"                    pass "member of srcfl (org token)" FTW_DEPLOY_HOME="$tmp/home-token"
  check "token: not a member (404)"              fail "is not a member of srcfl" FTW_DEPLOY_HOME="$tmp/home-token" STUB_MEMBER=404
  check "token: refused (401)"                   fail "was refused" FTW_DEPLOY_HOME="$tmp/home-token" STUB_MEMBER=401
  chmod 644 "$tmp/home-token/github-org-read.token"
  check "token: readable by others"              fail "chmod 600" FTW_DEPLOY_HOME="$tmp/home-token"
  (( failures == 0 )) || { echo "$failures self-test case(s) failed"; exit 1; }
  echo "deploy-access self-test: all cases pass"
  exit 0
fi

fail() { printf 'deploy access: %s\n' "$*" >&2; [[ -z ${GITHUB_ACTIONS:-} ]] || printf '::error::%s\n' "$*"; exit 1; }

# --- What and where ---------------------------------------------------------

[[ ${GITHUB_REF:-} == refs/heads/main ]] ||
  fail "a deploy runs from main only, not ${GITHUB_REF:-an unknown ref}. Pick main under Use workflow from."
[[ ${DEPLOY_IOS:-} == true || ${DEPLOY_ANDROID:-} == true || ${DEPLOY_WEBAPP:-} == true ]] ||
  fail "nothing ticked: choose iOS, Android or the web app."

head=$(gh api "repos/$GITHUB_REPOSITORY/git/ref/heads/main" --jq .object.sha) ||
  fail "could not read main's head from GitHub."
[[ $GITHUB_SHA == "$head" ]] ||
  fail "this run is at ${GITHUB_SHA:0:8}, but main is now at ${head:0:8}. Start the deploy again: it ships main's head."
echo "main at ${head:0:8}: ios=${DEPLOY_IOS:-false} android=${DEPLOY_ANDROID:-false} webapp=${DEPLOY_WEBAPP:-false}"

# --- How membership is checked ------------------------------------------------

token_file=${FTW_DEPLOY_HOME:-$HOME/.ftw/deploy}/github-org-read.token
org_token=
if [[ -e $token_file ]]; then
  mode=$(stat -f %Lp "$token_file" 2>/dev/null || stat -c %a "$token_file")
  (( (8#$mode & 8#077) == 0 )) || fail "$token_file has mode $mode; chmod 600 it (or remove it)."
  org_token=$(tr -d '[:space:]' <"$token_file")
  [[ -n $org_token ]] || fail "$token_file is empty; fill it or remove it."
  [[ -z ${GITHUB_ACTIONS:-} ]] || echo "::add-mask::$org_token"
  echo "membership: asked of $org with the token in $token_file"
else
  # One list for everyone; an error, a 403 or a 404 stops the run.
  outside=$(gh api --paginate "repos/$GITHUB_REPOSITORY/collaborators?affiliation=outside" --jq '.[].login') ||
    fail "could not list the outside collaborators of $GITHUB_REPOSITORY, so membership of $org cannot be checked."
  echo "membership: anyone with write who is not an outside collaborator of $GITHUB_REPOSITORY"
fi

# --- Each person who started the run ----------------------------------------

people=("$GITHUB_ACTOR")
[[ -z ${GITHUB_TRIGGERING_ACTOR:-} || $GITHUB_TRIGGERING_ACTOR == "$GITHUB_ACTOR" ]] || people+=("$GITHUB_TRIGGERING_ACTOR")

for who in "${people[@]}"; do
  [[ $who =~ ^[A-Za-z0-9-]+$ ]] || fail "'$who' is not a GitHub user name."

  role=$(gh api "repos/$GITHUB_REPOSITORY/collaborators/$who/permission" --jq .role_name) ||
    fail "could not read $who's role on $GITHUB_REPOSITORY."
  case $role in
    admin) ;;
    *) fail "$who has '$role' on $GITHUB_REPOSITORY; a deploy needs admin." ;;
  esac

  if [[ -n $org_token ]]; then
    # 204: a member. 404: not a member, or the token cannot see the members.
    status=$(GH_TOKEN=$org_token gh api --include "orgs/$org/members/$who" 2>/dev/null |
      sed -n '1s/^HTTP\/[0-9.]* \([0-9][0-9][0-9]\).*/\1/p') || true
    case $status in
      204) how="member of $org (org token)" ;;
      404) fail "$who is not a member of $org (or the token in $token_file cannot read its members)." ;;
      401|403) fail "the token in $token_file was refused (HTTP $status): renew it with Members: read on $org, or remove it." ;;
      *) fail "could not check $who's membership of $org (HTTP ${status:-none})." ;;
    esac
  else
    ! grep -qixF -- "$who" <<<"$outside" ||
      fail "$who is an outside collaborator of $GITHUB_REPOSITORY, not a member of $org; a deploy needs a member."
    how="member of $org (not an outside collaborator)"
  fi
  echo "$who: $role on $GITHUB_REPOSITORY, $how"
done
