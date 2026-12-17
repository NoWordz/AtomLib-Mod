# Standalone AtomLib host starters

[简体中文](README.md) · [Original Fabric 1.21.1 project](fabric-1.21.1/README_EN.md) · [Generator and verifier](starter.py)

Choose one target, extract `atomlibstarter-<Target>.zip`, and follow the included English README with the matching JDK and AtomLib Maven input. Each archive contains its own Gradle wrapper and works outside this repository. Fabric projects also use Fabric API. Install only one starter at a time because all variants use the same mod ID.

**Only the optional `atomlibstarter` mod registers O.** In a world, press O to open, Space or the control bar to pause and resume, and Esc to close. The sky and controls use separate cached regions. The satellite and trail use a per-screen clock. Recording is off by default.

| Minecraft | Loader | JDK | Target |
| --- | --- | --- | --- |
| 1.20.1 | Fabric | 17 | `1.20.1-fabric` |
| 1.20.1 | Forge | 17 | `1.20.1-forge` |
| 1.21.1 | Fabric | 21 | `1.21.1-fabric` |
| 1.21.1 | NeoForge | 21 | `1.21.1-neoforge` |
| 1.21.11 | Fabric | 21 | `1.21.11-fabric` |
| 26.1.2 | Fabric | 25 | `26.1.2-fabric` |
| 26.2 | Fabric | 25 | `26.2-fabric` |
| 26.3 | Fabric | 25 | `26.3-fabric` |

## Generate from this repository

Use Python 3.11 or later from the repository root and choose a fresh output directory for each invocation. Packaging alone requires no JDK.

```sh
python templates/starter.py --out build/starter-eight/packages
python templates/starter.py --out build/starter-eight/verify --repo build/phase-detail/maven --jobs 2
```

The first command writes eight standalone projects to `zips/`. The second extracts them into `projects/`, runs offline builds and checks each host JAR. See `logs/` and `results.json`. Replace `--repo` with the Maven directory containing `com/atom/lib`. Use `--target 26.2-fabric` to select one target. Configure `JAVA17_HOME`, `JAVA21_HOME`, `JAVA25_HOME` and Gradle dependency caches for a full build. The script never launches the game or deploys a mod.

The [original project](fabric-1.21.1/) provides shared artwork, clock and translations. [Adapters](ports/) handle loader, input and GUI differences. Fabric 1.20.1 uses Loader 0.16.10 to satisfy Fabric API 0.92.6. The four newer targets reserve a GUI texture and borrow its frame. Earlier targets flush Minecraft batches before drawing to the main target. Build checks do not verify in-game behavior.
