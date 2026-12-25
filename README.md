# Emuvo: source code of the open-source components

[Русская версия](README.ru.md)

Emuvo is an Android app that plays games with open-source emulators. This repository holds the source
code of the **open-source components that Emuvo ships**, for every released version of the app:

- the exact version (repository and commit) of each emulator core and library;
- Emuvo's changes to them (patch files, patch scripts, replaced files);
- the build scripts and build instructions Emuvo uses to make the binaries;
- Emuvo's own open-source code that runs together with these components (the game modules, shared
  `common` code, the open host app that can run the modules, native front-ends), under the licences
  stated in each file;
- the licence texts.

**What is not here:** Emuvo's own closed app (library, store, settings, browser) is not open source and
is not part of this repository. Upstream source trees are not copied into this repository: each one is
a git submodule pinned to the exact commit (`upstream/<component>`); see also "Mirror archives" below.

## Releases

Each released version of Emuvo has a tag `release/<versionName>-<versionCode>` (for example
`release/0.2.1-6`). Check out the tag of the version you have installed (Android shows it in Settings → Apps → Emuvo):

```
git clone <this repository>
cd cores
git checkout release/0.2.1-6
cat RELEASE.md            # the components of this release, their licences and status
```

`main` always holds the newest release. `releases.tsv` lists all releases with Emuvo's source commit.

## Layout

| Path | What |
|---|---|
| `RELEASE.md` | The release: app version, Emuvo source commit, edition, every component with licence, upstream commit and status |
| `components/<id>/UPSTREAM` | Upstream repository, exact commit (and tag), licences, submodules Emuvo's build leaves out |
| `components/<id>/patches/` | Emuvo's modifications: `.patch` files, patch scripts, replaced files, the build-script excerpt that applies them (`PATCHES.tsv` lists them) |
| `components/<id>/BUILD.md` | How the binary is built (toolchain, commands, order) |
| `components/<id>/LICENSES/` | Licence texts of the component |
| `components/<id>/STATUS` | Whether the component's source is complete in this release |
| `emuvo/` | Emuvo's open-source tree as in the app's repository: Gradle build, `common`, `open-host`, game modules, `tools/cores` (build-cores.sh, place-cores.sh, cores.lock, patches), `tools/ps2front`, `tools/glshim`, `tools/atrac`, `tools/archive` |
| `upstream/<id>` | Git submodule: the upstream tree at the exact commit |
| `fetch-upstream.sh` | Gets every upstream tree at its commit (or from the mirror archives) |
| `MIRRORS.md`, `MIRRORS.sha256` | Emuvo's mirror archives of the upstream trees for this release |
| `LICENSES/` | All licence texts used in this repository |

## Getting the complete source of a release

Either clone with submodules:

```
git clone --recurse-submodules <this repository>
```

or, to get only some components, and with the submodules Emuvo's build leaves out skipped:

```
./fetch-upstream.sh --list
./fetch-upstream.sh ppsspp clownmdemu            # into upstream-src/
./fetch-upstream.sh --from-mirror <release-assets-URL> ppsspp   # from Emuvo's mirror instead
```

Then follow `components/<id>/BUILD.md`. In short: `export ANDROID_NDK_HOME=...`, then from `emuvo/`:
`CORES_WORK=../upstream-src CORES_OUT=build/cores-out bash tools/cores/build-cores.sh <name>`.

## Mirror archives

The upstream repositories belong to their authors and can move or disappear. Copies of the upstream trees
are attached to the GitHub Release of a tag as archives; `MIRRORS.md` says which ones are there for the
release and gives their SHA-256. If a tree is not there and its repository cannot be reached, write to
support@emuvo.app: Emuvo sends the source (see the written offer below).

## Licences

Every component keeps its own licence (GPL-2.0, GPL-3.0, AGPL-3.0, LGPL-2.1, LGPL-3.0, MPL-2.0, ...): see
`components/<id>/LICENSES/` and the headers of the files. Emuvo's own open files are under the licence
in their header (`common`: GPL-2.0-or-later; others MIT, or GPL-3.0-or-later with the additional permission in `LICENSE-EXCEPTION.md`).

## Written offer

For at least three years after the last distribution of a version of Emuvo, and for as long as Emuvo
distributes it or offers support for it, Emuvo will give anyone (any third party) a complete
machine-readable copy of the corresponding source code of the open-source components of that version,
for no more than the cost of physically performing the distribution: write to support@emuvo.app with the
app version. The same source is available free of charge from this repository.

## Contact

support@emuvo.app
