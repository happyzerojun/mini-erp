# mllab: 재고 수요 예측 학습·서빙 실습

가상 데이터 실습이다. 실제 데이터가 아니므로 실제 비즈니스 성능을 주장하지 않는다. AI와 함께 작성한 코드다. 설계와 검증은 직접 했다.
설명과 실측은 [docs/ML-SERVING.md](../docs/ML-SERVING.md).

```bash
uv sync
# macOS 에서 lightgbm 이 libomp 를 못 찾으면(Homebrew libomp 가 없을 때), 설치한 가상환경 안의 lib_lightgbm.dylib 에만 rpath 를 추가한다
install_name_tool -add_rpath @loader_path/../../torch/lib .venv/lib/python3.14/site-packages/lightgbm/lib/lib_lightgbm.dylib
codesign --force --sign - .venv/lib/python3.14/site-packages/lightgbm/lib/lib_lightgbm.dylib

uv run python scripts/train.py                     # 학습·평가·모델 등록 (models/<해시>/, results/metrics.json)
uv run python -m mllab.registry_cli register <버전>  # 현재 버전 지정
uv run python scripts/experiments.py               # 망가뜨리기: 미래 누수, 분포 변화 (results/leak.json, drift.json)
uv run python scripts/bench.py                     # ONNX·PyTorch 일치와 지연, 온라인·배치 처리량
uv run python scripts/simulate.py                  # 안전재고 시뮬레이션
uv run pytest                                      # 15개
uv run uvicorn mllab.serve:app --port 8000         # 서빙
uv run python -m mllab.registry_cli rollback       # 롤백 뒤 POST /admin/reload
```

`models/` 와 `results/preds.csv` 는 재생성할 수 있어서 커밋하지 않는다.
