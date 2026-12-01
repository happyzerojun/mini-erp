import json, pathlib
import lightgbm as lgb
import numpy as np
import onnxruntime as ort
import torch
from . import registry
from .features import FEATURES
from .models import MLP, Prep, mlp_predict


class Bundle:
    """한 버전의 모델 3종(LightGBM, PyTorch MLP, ONNX MLP)과 전처리·기준 분포."""
    def __init__(self, version):
        if not registry.verify(version): raise ValueError(f"무결성 검사 실패: {version}")
        d = registry.ROOT / version
        self.version = version
        self.meta = json.loads((d / "meta.json").read_text())
        self.lgbm = lgb.Booster(model_file=str(d / "lgbm.txt"))
        self.prep = Prep.load(self.meta["prep"])
        sd = torch.load(d / "mlp.pt")
        self.mlp = MLP(sd["net.0.weight"].shape[1] - sd["emb.weight"].shape[1]); self.mlp.load_state_dict(sd); self.mlp.eval()
        so = ort.SessionOptions(); so.intra_op_num_threads = 1
        self.onnx = ort.InferenceSession(str(d / "mlp.onnx"), so, providers=["CPUExecutionProvider"])
        self.reference = {k: np.array(v) for k, v in self.meta["reference_sample"].items()}

    def predict(self, F, model="lightgbm"):
        if model == "lightgbm": return self.lgbm.predict(F[FEATURES])
        if model == "mlp": return mlp_predict(self.mlp, self.prep, F)
        if model == "mlp_onnx":
            x, i = self.prep.transform(F)
            return self.onnx.run(None, {"x": x, "item": i})[0]
        raise ValueError(model)
