"""Prepare a GAME 1.0.3 small Android comparison and compare exported JSON."""
import argparse
import hashlib
import importlib.util
import json
import shutil
import tempfile
from pathlib import Path
from time import perf_counter

MODELS = ("encoder", "dur2bd", "segmenter", "bd2dur", "estimator")


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def model_hashes(directory):
    return {
        (filename := f"{name}.onnx"): hashlib.sha256((directory / filename).read_bytes()).hexdigest()
        for name in MODELS
    }


def sampling_noise(step, count):
    import numpy as np

    state = step
    result = np.empty((1, count), dtype=np.float32)
    for i in range(count):
        state = (state * 1_664_525 + 1_013_904_223) & 0xFFFFFFFF
        result[0, i] = (state >> 8) / 16_777_216
    return result


def infer(audio, directory, fixed):
    import numpy as np
    import onnxruntime as ort

    ort.set_seed(0)
    options = ort.SessionOptions()
    options.intra_op_num_threads = 4
    started = perf_counter()
    encoder, dur2bd, segmenter, bd2dur, estimator = [
        ort.InferenceSession(str(directory / f"{name}.onnx"), options, providers=["CPUExecutionProvider"])
        for name in MODELS
    ]
    loaded = perf_counter()
    duration = np.array([audio.size / 44_100], dtype=np.float32)
    seg, est, mask = encoder.run(None, {"waveform": audio[None, :], "duration": duration})
    known, = dur2bd.run(None, {"durations": duration[None, :], "maskT": mask})
    boundaries = known
    threshold = np.array(0.2, dtype=np.float32)
    for step in range(8):
        inputs = {
            "x_seg": seg,
            "language": np.array([4], dtype=np.int64),
            "known_boundaries": known,
            "prev_boundaries": boundaries,
            "t": np.array([step / 8], dtype=np.float32),
            "maskT": mask,
            "threshold": threshold,
            "radius": np.array(2, dtype=np.int64),
        }
        if fixed:
            inputs["sampling_noise"] = sampling_noise(step, mask.shape[1])
        boundaries, = segmenter.run(None, inputs)
    durations, note_mask = bd2dur.run(None, {"boundaries": boundaries, "maskT": mask})
    presence, pitches = estimator.run(None, {
        "x_est": est, "boundaries": boundaries, "maskT": mask,
        "maskN": note_mask, "threshold": threshold,
    })
    ends = np.cumsum(durations[0], dtype=np.float64)
    starts = np.r_[0.0, ends[:-1]]
    if abs(ends[-1] - duration.item()) >= 0.03:
        raise ValueError("Unexpected note duration sum")
    return {
        "session_load_ms": round((loaded - started) * 1000),
        "inference_ms": round((perf_counter() - loaded) * 1000),
        "notes": [
            {"start": float(start), "end": float(end), "pitch": int(round(pitch))}
            for start, end, pitch, valid in zip(starts, ends, pitches[0], presence[0] & note_mask[0])
            if valid and end > start
        ],
    }


def prepare(audio2score, output):
    import numpy as np
    import onnx
    import soundfile as sf

    benchmark = audio2score / "out" / "yingzhefeng-benchmark"
    models = benchmark / "models"
    upstream = models / "game-small" / "GAME-1.0.3-small-onnx"
    config = read_json(upstream / "config.json")
    if config["samplerate"] != 44_100 or config["languages"]["zh"] != 4 or not config["loop"]:
        raise ValueError("Expected GAME 1.0.3 small")
    output.mkdir(parents=True)
    wav = output / "vocals.wav"
    shutil.copy2(benchmark / wav.name, wav)
    stereo, rate = sf.read(wav, dtype="float32", always_2d=True)
    if rate != 44_100 or len(stereo) != 30 * rate:
        raise ValueError("Expected the 30-second 44.1 kHz benchmark")
    audio = stereo.mean(axis=1, dtype=np.float32)
    metadata = {
        "pcm_sha256": hashlib.sha256(audio.astype("<f4", copy=False).tobytes()).hexdigest(),
        "sample_rate": rate, "sample_count": int(audio.size),
        "language": "zh", "steps": 8, "origin_ms": 60_000,
    }

    # Run the original vocal-only desktop entry point before making any other sessions.
    script = audio2score / "desktop" / "benchmarks" / "yingzhefeng_infer.py"
    spec = importlib.util.spec_from_file_location("yingzhefeng", script)
    desktop = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(desktop)
    with tempfile.TemporaryDirectory(prefix="pisces-game-reference-") as temp:
        folder = Path(temp)
        shutil.copy2(wav, folder)
        desktop.infer_game(folder, models, seed=0, tracks=("vocals",))
        report = read_json(folder / "game-vocals.json")
        write_json(output / "desktop-original.json", {
            **report, **metadata, "model_sha256": model_hashes(upstream), "fixed_sampling": False,
        })

    for fixed, name in ((False, "seed0"), (True, "fixed")):
        directory = output / f"models-{name}"
        shutil.copytree(upstream, directory)
        path = directory / "segmenter.onnx"
        model = onnx.load(path)
        node, = [node for node in model.graph.node if node.op_type == "RandomUniformLike"]
        if fixed:
            model.graph.node.remove(node)
            model.graph.input.append(
                onnx.helper.make_tensor_value_info("sampling_noise", onnx.TensorProto.FLOAT, ["B", "T"])
            )
            for consumer in model.graph.node:
                for index, value in enumerate(consumer.input):
                    if value == node.output[0]:
                        consumer.input[index] = "sampling_noise"
        else:
            # Java ORT exposes no process-wide set_seed. Seed this node in the graph.
            node.attribute.append(onnx.helper.make_attribute("seed", 0.0))
        onnx.checker.check_model(model)
        onnx.save(model, path)
        report = infer(audio, directory, fixed)
        write_json(output / f"desktop-{name}.json", {
            **report, **metadata, "model_sha256": model_hashes(directory), "fixed_sampling": fixed,
        })
        print(f"{name}: {len(report['notes'])} notes, {report['inference_ms']} ms")


def compare(reference, candidate, allow_model_difference):
    ref = read_json(reference)
    run = read_json(candidate)
    fields = ["pcm_sha256", "sample_rate", "sample_count", "language", "steps", "origin_ms"]
    if not allow_model_difference:
        fields += ["model_sha256", "fixed_sampling"]
    for field in fields:
        if ref[field] != run[field]:
            raise ValueError(f"Inputs differ in {field}")
    expected, actual = ref["notes"], run["notes"]
    # Maximum ordered same-pitch matches within 50 ms onset, then minimum timing error.
    scores = [[(0, 0.0)] * (len(actual) + 1) for _ in range(len(expected) + 1)]
    parent = [[None] * (len(actual) + 1) for _ in range(len(expected) + 1)]
    for i, note in enumerate(expected, 1):
        for j, other in enumerate(actual, 1):
            choices = [(scores[i - 1][j], (i - 1, j)), (scores[i][j - 1], (i, j - 1))]
            onset = abs(note["start"] - other["start"])
            if note["pitch"] == other["pitch"] and onset <= 0.05:
                count, error = scores[i - 1][j - 1]
                offset = abs(note["end"] - other["end"])
                choices.append(((count + 1, error - onset - offset), (i - 1, j - 1)))
            scores[i][j], parent[i][j] = max(choices, key=lambda choice: choice[0])
    matches = []
    i, j = len(expected), len(actual)
    while i and j:
        prev_i, prev_j = parent[i][j]
        if prev_i < i and prev_j < j:
            matches.append((prev_i, prev_j))
        i, j = prev_i, prev_j
    misses = set(range(len(expected))) - {i for i, _ in matches}
    extras = set(range(len(actual))) - {j for _, j in matches}
    print(json.dumps({
        "reference_notes": len(expected),
        "candidate_notes": len(actual),
        "matched_notes": len(matches),
        "onset_max_abs_ms": round(max((abs(expected[i]["start"] - actual[j]["start"])
                                      for i, j in matches), default=0) * 1000, 3),
        "offset_max_abs_ms": round(max((abs(expected[i]["end"] - actual[j]["end"])
                                       for i, j in matches), default=0) * 1000, 3),
        "missed": [expected[i] for i in sorted(misses)],
        "extra": [actual[j] for j in sorted(extras)],
    }, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prep = commands.add_parser("prepare")
    prep.add_argument("audio2score", type=Path)
    prep.add_argument("output", type=Path)
    diff = commands.add_parser("compare")
    diff.add_argument("reference", type=Path)
    diff.add_argument("candidate", type=Path)
    diff.add_argument("--allow-model-difference", action="store_true")
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args.audio2score, args.output)
    else:
        compare(args.reference, args.candidate, args.allow_model_difference)


if __name__ == "__main__":
    main()
