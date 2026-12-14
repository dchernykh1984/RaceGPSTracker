# Specifications

The app is developed spec-first with [Spec Kit](https://github.com/github/spec-kit), whose skills
both coding agents here (Claude Code and Codex) carry.

```
specs/
  <NNN>-<short-name>/         one feature
    spec.md                   what and why, for the rider and the organizer
    plan.md, research.md,     how it will be built, once the spec is reviewed
    data-model.md, contracts/,
    quickstart.md
    tasks.md                  the work, slice by slice
```

The principles every plan is checked against are in
[`.specify/memory/constitution.md`](../.specify/memory/constitution.md).

- [`001-rider-tracker/`](001-rider-tracker/) -- the app itself: recording, sending, the ride's file,
  the call for help. Its other side, the site's API for the phone, is cycling-site
  `specs/447-online-judge/contracts/tracker-api.md`.
