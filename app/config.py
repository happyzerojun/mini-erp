from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """환경 변수 또는 .env 로 덮어쓴다. 접두어 없이 대문자 이름을 쓴다."""

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    mongo_url: str = "mongodb://localhost:27018/?directConnection=true"
    mongo_db: str = "erp_query"
    kafka_bootstrap: str = "localhost:19092"
    kafka_topic: str = "erp.stock.events"
    kafka_group: str = "erp-query"
    consumer_enabled: bool = True
    ensure_indexes: bool = True   # 부하 시험에서 인덱스 없는 상태를 만들 때만 끈다
    # after: 반영한 뒤 오프셋 커밋(at-least-once, 기본). before: 반영 전에 커밋(실험용, 죽으면 유실)
    commit_mode: str = "after"
    max_page_size: int = 200
    default_page_size: int = 50
