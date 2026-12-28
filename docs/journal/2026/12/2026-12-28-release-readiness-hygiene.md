# Release Readiness Hygiene

Status: Open hygiene

## HYG-001

- Status: RESOLVED
- Location: `README.md`
- Evidence: The documented distributed CAR path omitted the organization hierarchy used by the warehouse.
- Resolution: The path now includes `org/simplemodeling/textus`.

## HYG-002

- Status: OPEN
- Owner: CNCF CAR lint metadata
- Location: `project/plugins.sbt`
- Evidence: Strict CAR lint reports `build.sbt-cozy-latest` because its metadata identifies `0.1.18` as latest, while the official SimpleModeling.org repository supplies `0.1.19` and Cozy 0.3.9 generation succeeds with it.
- Risk: The warning can be mistaken for a project dependency defect during release readiness review.
- Priority: Low
- Boundary: Update the CAR lint version metadata after the published plugin catalog is refreshed. Do not downgrade this project from the official `sbt-cozy` 0.1.19 dependency.
