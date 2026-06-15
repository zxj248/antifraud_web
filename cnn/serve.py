"""
本地 TextCNN 初筛服务：供 antifraud_web 在调用大模型前快速判别文本是否疑似诈骗。

启动:
  pip install -r requirements.txt
  # 可选：自定义路径（默认与本脚本同目录下的 textcnn_fraud_model.h5）
  set CNN_MODEL_H5=E:\\antifraud\\cnn\\textcnn_fraud_model.h5
  uvicorn serve:app --host 127.0.0.1 --port 18888
  # 无 .h5 时仍可启动；GET /health 查看 model_exists；首次 /predict 时再加载权重

环境变量:
  CNN_MODEL_H5   模型路径（默认 <本目录>/textcnn_fraud_model.h5）
  CNN_TOKENIZER  tokenizer.json（默认 <本目录>/tokenizer.json）
  CNN_MAX_SEQ    序列长度（默认 200）
"""
from __future__ import annotations

import json
import os
from pathlib import Path

import jieba
import uvicorn
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

BASE_DIR = Path(__file__).resolve().parent
MODEL_PATH = Path(os.environ.get("CNN_MODEL_H5", str(BASE_DIR / "textcnn_fraud_model.h5")))
TOKENIZER_PATH = Path(os.environ.get("CNN_TOKENIZER", str(BASE_DIR / "tokenizer.json")))
MAX_SEQ_LENGTH = int(os.environ.get("CNN_MAX_SEQ", "200"))

app = FastAPI(title="ATF TextCNN Prescreen", version="1.0")

_model = None
_tokenizer = None


def _load():
    global _model, _tokenizer
    if _model is not None:
        return
    from tensorflow.keras.models import load_model
    from tensorflow.keras.preprocessing.text import tokenizer_from_json

    if not MODEL_PATH.is_file():
        raise FileNotFoundError(f"找不到模型文件: {MODEL_PATH}")
    if not TOKENIZER_PATH.is_file():
        raise FileNotFoundError(f"找不到 tokenizer: {TOKENIZER_PATH}")
    print(f"[CNN] 加载模型: {MODEL_PATH}", flush=True)
    _model = load_model(str(MODEL_PATH))
    with open(TOKENIZER_PATH, "r", encoding="utf-8") as f:
        _tokenizer = tokenizer_from_json(json.load(f))
    print("[CNN] 加载完成", flush=True)


class PredictRequest(BaseModel):
    text: str = Field(..., description="待判别文本（建议为 OCR/ASR 合并后的正文）")
    threshold: float = Field(0.5, ge=0.0, le=1.0, description="大于该分数判为诈骗类")


class PredictResponse(BaseModel):
    fraud: bool
    score: float
    label: str


@app.get("/health")
def health():
    """不强制加载模型，便于先起服务、再放 .h5 后由首次 /predict 懒加载。"""
    return {
        "status": "ok",
        "model_path": str(MODEL_PATH),
        "model_exists": MODEL_PATH.is_file(),
        "tokenizer_path": str(TOKENIZER_PATH),
        "tokenizer_exists": TOKENIZER_PATH.is_file(),
        "model_loaded": _model is not None,
    }


@app.post("/predict", response_model=PredictResponse)
def predict(req: PredictRequest):
    from tensorflow.keras.preprocessing.sequence import pad_sequences

    text = (req.text or "").strip()
    if not text:
        return PredictResponse(fraud=False, score=0.0, label="空文本")
    if not MODEL_PATH.is_file():
        raise HTTPException(
            status_code=503,
            detail=f"模型文件不存在，请将 textcnn_fraud_model.h5 放到: {MODEL_PATH}",
        )
    if not TOKENIZER_PATH.is_file():
        raise HTTPException(
            status_code=503,
            detail=f"tokenizer 不存在: {TOKENIZER_PATH}",
        )
    _load()

    cut = " ".join(jieba.lcut(str(text)))
    seq = _tokenizer.texts_to_sequences([cut])
    padded = pad_sequences(seq, maxlen=MAX_SEQ_LENGTH)
    score = float(_model.predict(padded, verbose=0)[0][0])
    fraud = score > req.threshold
    label = "诈骗文本" if fraud else "正常文本"
    return PredictResponse(fraud=fraud, score=score, label=label)


if __name__ == "__main__":
    uvicorn.run("serve:app", host="127.0.0.1", port=int(os.environ.get("CNN_PORT", "18888")), reload=False)
