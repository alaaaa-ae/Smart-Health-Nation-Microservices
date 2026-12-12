FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

WORKDIR /app

# Utilisateur non-root.
RUN addgroup --system app && adduser --system --ingroup app app

# Dépendances d'abord (cache de couche). Aucun secret n'est copié dans l'image.
COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

# Seuls le code et les artefacts de modèle sont embarqués : ni .env, ni CSV de
# patients (dataset/), ni notebook, ni tests.
COPY app ./app
COPY modele ./modele

# /app/modele est un point de montage (volume nommé) : le dossier est créé puis
# attribué à l'utilisateur non-root AVANT le chown global, pour rester inscriptible.
RUN mkdir -p /app/modele && chown -R app:app /app
USER app

EXPOSE 8008
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8008"]
