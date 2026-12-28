FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_NO_CACHE_DIR=1
WORKDIR /srv/nexus
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY nexus_api ./nexus_api
COPY migrations ./migrations
COPY alembic.ini .
EXPOSE 8080
CMD ["sh", "-c", "alembic upgrade head && exec uvicorn nexus_api.main:app --host 0.0.0.0 --port 8080 --proxy-headers"]
