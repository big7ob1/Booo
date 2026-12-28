#!/bin/bash
# Git checkpoint / release-tag discipline for the Boooo project (Phase 2 hardening).
# Usage:
#   bash scripts/release_checkpoint.sh "commit message"            # commit everything
#   bash scripts/release_checkpoint.sh "commit message" v7.1.3     # commit + tag
# Never deletes tags or history; refuses to re-tag an existing tag name.
set -e
cd /home/z/my-project
MSG="${1:?usage: release_checkpoint.sh <message> [tag]}"
TAG="$2"
git add -A
if git diff --cached --quiet; then
  echo "nothing to commit"
else
  git commit -m "$MSG"
  echo "committed"
fi
if [ -n "$TAG" ]; then
  if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null 2>&1; then
    echo "tag already exists: $TAG"
  else
    git tag "$TAG"
    echo "tagged: $TAG"
  fi
fi
git log --oneline | head -5
