# Development Script Prepare Separation Hygiene

Status: Open hygiene

## Finding

The development launcher path is not prepare-separated. With
`CNCF_LAUNCHER_DEV_DIR`, `scripts/cncf-launcher.sh` invokes top-level SBT, and
`scripts/run-server.sh` has no project-owned aggregate prepare entry or
digest-backed freshness gate equivalent to ArtScene.

## Required direction

- Add one bounded prepare entry for launcher, component, CAR, dependency, and
  runtime evidence through the shared serialized SBT runner.
- Keep the maintained launcher/runtime path top-level-SBT-free after prepare.
- Reject missing or stale evidence from explicit input/artifact digests.
- Reuse current preparation during ordinary compile-and-restart repairs.

## Completion evidence

Prepare succeeds under serialization; launcher/runtime scripts contain no
top-level SBT; current evidence launches; missing or stale evidence fails early
without implicit preparation.
