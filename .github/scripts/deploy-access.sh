#!/usr/bin/env bash
# Who may deploy, and what: the first job of .github/workflows/deploy.yml.
#
# Passes only when the run is on main, at main's head, with at least one
# platform ticked, and everyone who started it (the actor, and whoever
# re-ran it) is a member of the srcfl organization with write, maintain or
# admin on this repository. Anything it cannot check fails it.
#
# From the environment: GITHUB_REF, GITHUB_SHA, GITHUB_REPOSITORY,
# GITHUB_ACTOR, GITHUB_TRIGGERING_ACTOR, GH_TOKEN (the job's GITHUB_TOKEN),
# DEPLOY_IOS, DEPLOY_ANDROID, DEPLOY_WEBAPP ("true" or "false").
#
# The job's token cannot see private organization memberships, so the
# membership check reads a fine-grained token with the organization
# permission Members: read from
#   ${FTW_DEPLOY_HOME:-$HOME/.ftw/deploy}/github-org-read.token
# (mode 600) in the runner's account. No token is ever printed.
set -euo pipefail

org=srcfl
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

# --- The token that sees the organization's members --------------------------

token_file=${FTW_DEPLOY_HOME:-$HOME/.ftw/deploy}/github-org-read.token
[[ -f $token_file ]] ||
  fail "no $token_file on the runner. Put a fine-grained GitHub token there, owned by $org with the organization permission Members: read and nothing else, then chmod 600 it (docs/deploy.md)."
mode=$(stat -f %Lp "$token_file" 2>/dev/null || stat -c %a "$token_file")
(( (8#$mode & 8#077) == 0 )) || fail "$token_file has mode $mode; chmod 600 it."
org_token=$(tr -d '[:space:]' <"$token_file")
[[ -n $org_token ]] || fail "$token_file is empty."
[[ -z ${GITHUB_ACTIONS:-} ]] || echo "::add-mask::$org_token"

# --- Each person who started the run ----------------------------------------

people=("$GITHUB_ACTOR")
[[ -z ${GITHUB_TRIGGERING_ACTOR:-} || $GITHUB_TRIGGERING_ACTOR == "$GITHUB_ACTOR" ]] || people+=("$GITHUB_TRIGGERING_ACTOR")

for who in "${people[@]}"; do
  [[ $who =~ ^[A-Za-z0-9-]+$ ]] || fail "'$who' is not a GitHub user name."

  role=$(gh api "repos/$GITHUB_REPOSITORY/collaborators/$who/permission" --jq .role_name 2>/dev/null) ||
    fail "$who has no access to $GITHUB_REPOSITORY."
  case $role in
    write|maintain|admin) ;;
    *) fail "$who has '$role' on $GITHUB_REPOSITORY; a deploy needs write, maintain or admin." ;;
  esac

  # 204: a member. 404: not a member, or the token cannot see the members.
  status=$(GH_TOKEN=$org_token gh api --include "orgs/$org/members/$who" 2>/dev/null |
    sed -n '1s/^HTTP\/[0-9.]* \([0-9][0-9][0-9]\).*/\1/p') || true
  case $status in
    204) ;;
    404) fail "$who is not a member of $org (or the token in $token_file cannot read its members)." ;;
    401|403) fail "the token in $token_file was refused (HTTP $status): renew it, with Members: read on $org." ;;
    *) fail "could not check $who's membership of $org (HTTP ${status:-none})." ;;
  esac
  echo "$who: $role on $GITHUB_REPOSITORY, member of $org"
done
