#!/usr/bin/env bash
# Puts the pictures pr-shots.sh took on their pull request: one commit with
# only the pictures, pushed to `<branch>-shots` (replaced on each run), and
# one comment that each run rewrites in place.
#
#   GH_TOKEN=… appleApp/scripts/pr-shots-publish.sh <dir> <pr number> <branch> [<commit>]
#
# <commit> names what the pictures show; a pull request's job checks out a
# merge commit, so it passes the branch's own head.
# Runs in a checkout of this repository whose `origin` takes a push.
set -euo pipefail
dir=$1
pr=$2
branch=$3
built=${4:-$(git rev-parse HEAD)}
repo=${GITHUB_REPOSITORY:-srcfl/ftw-app}
shots="$branch-shots"
marker='<!-- ftw-pr-shots -->'

# A commit of the pictures alone, built beside the work tree, never in it.
index=$(mktemp)
rm -f "$index"
for f in "$dir"/*.png; do
  blob=$(git hash-object -w "$f")
  GIT_INDEX_FILE=$index git update-index --add --cacheinfo "100644,$blob,$(basename "$f")"
done
tree=$(GIT_INDEX_FILE=$index git write-tree)
rm -f "$index"
head=${built:0:8}
commit=$(git -c user.name="FTW pictures" -c user.email="noreply@ftw.energy" \
  commit-tree "$tree" -m "Pictures for review: $branch at $head (#$pr)")
git push --force origin "${commit}:refs/heads/${shots}"

# The comment: a row of the dark tabs, then Home in light.
base="https://github.com/$repo/blob/$commit"
cell() { echo "<img src=\"$base/$1.png?raw=true\" width=\"150\">"; }
body=$(cat <<EOF
$marker
**The demo in Swedish**, iPhone 16 (393 pt, as the drawing), built from $head.

| Hem | Laddning | Plan | Historik | Elpris | Inställningar |
|---|---|---|---|---|---|
| $(cell 1-hem) | $(cell 2-laddning) | $(cell 3-plan) | $(cell 4-historik) | $(cell 5-elpris) | $(cell 6-installningar) |

Hem in light: $(cell 7-hem-ljus)

Taken on the Mac mini by \`appleApp/scripts/pr-shots.sh\`; every push replaces them.
EOF
)

id=$(gh api "repos/$repo/issues/$pr/comments" --paginate \
  --jq ".[] | select(.body | startswith(\"$marker\")) | .id" | tail -1)
if [ -n "$id" ]; then
  gh api -X PATCH "repos/$repo/issues/comments/$id" -f body="$body" >/dev/null
else
  gh api "repos/$repo/issues/$pr/comments" -f body="$body" >/dev/null
fi
echo "Pictures on #$pr from $commit"
