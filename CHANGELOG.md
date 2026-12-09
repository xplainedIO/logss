# Changelog

All notable changes to logss are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/),
and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- React UI: request list, call tree with SQL values, routes view and N+1 list.
- N+1 detection with four kinds (`lazy_load`, `repository_loop`, `select_before_save`, `write_loop`) and a
  suggested fix for each.
- `logss.n-plus-one.min-repeats` setting.

## [0.1.0]

- First release.
