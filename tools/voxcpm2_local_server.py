#!/usr/bin/env python3
"""
Local VoxCPM2 Gradio Server for Khmer AI Voice Studio (SRT).
Run on a PC/Laptop with NVIDIA GPU (8GB+ VRAM):
  pip install voxcpm gradio soundfile
  python voxcpm2_local_server.py
"""
import argparse
import tempfile
import soundfile as sf
import gradio as gr
from voxcpm import VoxCPM


def main():
    parser = argparse.ArgumentParser(description="Local VoxCPM2 SRT Server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=7860)
    parser.add_argument("--no-share", action="store_true", help="Disable Gradio public .gradio.live link")
    args = parser.parse_args()

    print("Loading openbmb/VoxCPM2...")
    model = VoxCPM.from_pretrained("openbmb/VoxCPM2")
    sr = getattr(getattr(model, "tts_model", None), "sample_rate", 48000)
    print(f"VoxCPM2 ready (sample_rate={sr})")

    def generate(
        text_input,
        control_instruction="",
        reference_wav_path_input=None,
        use_prompt_text=False,
        prompt_text_input="",
        cfg_value_input=2.0,
        do_normalize=False,
        denoise=False,
    ):
        ref_path = reference_wav_path_input if isinstance(reference_wav_path_input, str) else None
        wav = model.generate(
            text=text_input,
            prompt_wav_path=ref_path,
            prompt_text=prompt_text_input if (use_prompt_text and prompt_text_input) else None,
            cfg_value=float(cfg_value_input or 2.0),
            inference_timesteps=10,
            normalize=bool(do_normalize),
            denoise=bool(denoise),
        )
        out = tempfile.NamedTemporaryFile(suffix=".wav", delete=False)
        sf.write(out.name, wav, sr)
        return out.name

    demo = gr.Interface(
        fn=generate,
        api_name="generate",
        inputs=[
            gr.Textbox(label="text_input"),
            gr.Textbox(label="control_instruction", value=""),
            gr.Audio(type="filepath", label="reference_wav_path_input"),
            gr.Checkbox(value=False, label="use_prompt_text"),
            gr.Textbox(value="", label="prompt_text_input"),
            gr.Slider(1.0, 5.0, value=2.0, label="cfg_value_input"),
            gr.Checkbox(value=False, label="do_normalize"),
            gr.Checkbox(value=False, label="denoise"),
        ],
        outputs=gr.Audio(type="filepath"),
        title="VoxCPM2 Local SRT Server",
    )
    demo.queue().launch(server_name=args.host, server_port=args.port, share=not args.no_share)


if __name__ == "__main__":
    main()
