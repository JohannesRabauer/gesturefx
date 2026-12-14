# Archived: lightsaber + object detector

Removed from the app because object detection was not reliable enough. Nothing in this folder is compiled.

What is here (same package paths as under `src/main/java`):

| File | Role |
|---|---|
| `fx/Saber.java` | blade renderer (glow, particles) |
| `gesture/SaberTracker.java` | grip + held-object logic that decided when and where the blade appears |
| `tracking/ObjectDetector.java` | YOLOX through OpenCV DNN (int8 model `models/object_detection_yolox_2022nov_int8.onnx`) |
| `tracking/OrtYolo.java` | optional ONNX Runtime + DirectML path for a float32 YOLOX (about 30 ms instead of 300 ms) |
| `tracking/ObjectWatcher.java` | runs the detector on its own thread, hands the newest boxes to the main loop |
| `ObjCheck.java`, `EffectsPreview.java` | command line checks that timed / rendered the detector and the saber on a photo |
| `tools/setup-gpu.ps1` | downloads ONNX Runtime + DirectML + the float32 model into `gpu/` |

To bring it back:

1. Move the files back under `src/main/java/dev/gesturefx/...` and `tools/`.
2. Re-add this dependency to `pom.xml` (only `OrtYolo` needs it):
   ```xml
   <dependency>
     <groupId>io.github.eduramiba</groupId>
     <artifactId>onnxruntime-directml</artifactId>
     <version>1.26.0</version>
   </dependency>
   ```
3. In `EffectManager` add a `Saber` field, `updateSaber(SaberTracker.State, dt)`, `saberOn()` and `saber.render(g)`.
4. In `App` run `ObjectWatcher.create(modelDir)`, offer it frames from the tracking thread, feed `SaberTracker.update(hands, dets, dt)`
   and pass the state to `fx.updateSaber`. The last commit that still had all of this wired up is `bcb8bc8`
   (`git show bcb8bc8:src/main/java/dev/gesturefx/App.java`).
