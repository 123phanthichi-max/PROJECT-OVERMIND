#!/usr/bin/env python3
"""One-shot CPU smoke test for AirLLM on a small model."""
from __future__ import annotations

import argparse
import resource
import sys
import time

DEFAULT_MODEL = "Qwen/Qwen2.5-1.5B-Instruct"

def peak_rss_mib() -> float:
    # Linux reports ru_maxrss in KiB.
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0

def main() -> int:
    parser = argparse.ArgumentParser(description="Test AirLLM CPU inference")
    parser.add_argument("--model", default=DEFAULT_MODEL)
    parser.add_argument("--prompt", default="Explain what a software test is in two sentences.")
    parser.add_argument("--max-seq-len", type=int, default=256)
    parser.add_argument("--max-new-tokens", type=int, default=48)
    args = parser.parse_args()

    if not 32 <= args.max_seq_len <= 512:
        parser.error("--max-seq-len must be between 32 and 512")
    if not 1 <= args.max_new_tokens <= 128:
        parser.error("--max-new-tokens must be between 1 and 128")
    if len(args.prompt) > 3000:
        parser.error("--prompt is too long")

    try:
        import torch
        from airllm import AutoModel
    except ImportError as exc:
        print(f"Missing dependency: {exc}", file=sys.stderr)
        print("Install a CPU-only PyTorch build, then install airllm.", file=sys.stderr)
        return 2

    if torch.cuda.is_available():
        print("Note: CUDA is visible, but this smoke test deliberately selects CPU.")
    print(f"Loading {args.model} on CPU. First run downloads and shards model weights.")
    started = time.monotonic()
    model = AutoModel.from_pretrained(
        args.model,
        device="cpu",
        max_seq_len=args.max_seq_len,
        prefetching=False,
    )
    print(f"Model loaded in {time.monotonic() - started:.1f}s")
    tokens = model.tokenizer(
        [args.prompt],
        return_tensors="pt",
        return_attention_mask=True,
        truncation=True,
        max_length=args.max_seq_len,
        padding=False,
    )
    input_ids = tokens["input_ids"].to(model.device)
    attention_mask = tokens["attention_mask"].to(model.device)
    started = time.monotonic()
    with torch.inference_mode():
        result = model.generate(
            input_ids,
            attention_mask=attention_mask,
            max_new_tokens=args.max_new_tokens,
            use_cache=True,
            return_dict_in_generate=True,
        )
    generated = result.sequences[0][input_ids.shape[1]:]
    print("\n--- MODEL OUTPUT ---")
    print(model.tokenizer.decode(generated, skip_special_tokens=True))
    print("\n--- RESOURCE REPORT ---")
    print(f"Peak process RSS: {peak_rss_mib():.0f} MiB")
    print(f"Generation time: {time.monotonic() - started:.1f}s")
    print("Device: CPU")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
