FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /srv
COPY pyproject.toml ./
# 런타임 의존성만 설치한다(개발용 도구는 제외).
RUN pip install --no-cache-dir "fastapi>=0.115" "uvicorn[standard]" "pydantic>=2.9" pydantic-settings "aiokafka>=0.12" "pymongo>=4.13"
COPY app ./app
RUN useradd --system --uid 1001 pyq
USER pyq
EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=3s --retries=5 CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://localhost:8000/health').status==200 else 1)"
CMD ["uvicorn", "--factory", "app.main:create_app", "--host", "0.0.0.0", "--port", "8000"]
