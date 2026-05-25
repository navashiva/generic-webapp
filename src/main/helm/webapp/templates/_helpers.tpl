{{/*
Expand the name of the chart.
*/}}
{{- define "webapp.name" -}}
{{- default .Chart.Name .Values.global.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Create a default fully qualified app name.
Truncated at 63 chars due to Kubernetes DNS naming constraints.
If the release name already contains the chart name, the chart name is not appended.
*/}}
{{- define "webapp.fullname" -}}
{{- if .Values.global.fullnameOverride }}
{{- .Values.global.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.global.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{/*
Create chart name and version as used by the chart label.
*/}}
{{- define "webapp.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Common labels applied to every resource in this chart.
*/}}
{{- define "webapp.labels" -}}
helm.sh/chart: {{ include "webapp.chart" . }}
{{ include "webapp.selectorLabels" . }}
{{- if .Chart.AppVersion }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
Selector labels — used in matchLabels and Pod template labels.
*/}}
{{- define "webapp.selectorLabels" -}}
app.kubernetes.io/name: {{ include "webapp.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/* ───────────────────────────── Frontend ───────────────────────────── */}}

{{/*
Frontend component resource name.
*/}}
{{- define "webapp.frontend.name" -}}
{{- printf "%s-frontend" (include "webapp.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Frontend common labels (includes component label).
*/}}
{{- define "webapp.frontend.labels" -}}
{{ include "webapp.labels" . }}
app.kubernetes.io/component: frontend
{{- end }}

{{/*
Frontend selector labels — used in matchLabels and Pod template labels.
*/}}
{{- define "webapp.frontend.selectorLabels" -}}
{{ include "webapp.selectorLabels" . }}
app.kubernetes.io/component: frontend
{{- end }}

{{/* ───────────────────────────── Backend ────────────────────────────── */}}

{{/*
Backend component resource name.
*/}}
{{- define "webapp.backend.name" -}}
{{- printf "%s-backend" (include "webapp.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Backend common labels.
*/}}
{{- define "webapp.backend.labels" -}}
{{ include "webapp.labels" . }}
app.kubernetes.io/component: backend
{{- end }}

{{/*
Backend selector labels.
*/}}
{{- define "webapp.backend.selectorLabels" -}}
{{ include "webapp.selectorLabels" . }}
app.kubernetes.io/component: backend
{{- end }}

{{/* ───────────────────────────── Database ───────────────────────────── */}}

{{/*
CloudNativePG Cluster resource name.
Defaults to {fullname}-db unless database.name is explicitly set.
*/}}
{{- define "webapp.database.name" -}}
{{- if .Values.database.name }}
{{- .Values.database.name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-db" (include "webapp.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}

{{/*
Database common labels.
*/}}
{{- define "webapp.database.labels" -}}
{{ include "webapp.labels" . }}
app.kubernetes.io/component: database
{{- end }}

{{/*
CloudNativePG auto-generated app secret name: {cluster-name}-app
The CNPG operator creates this secret containing:
  username, password, host, port, dbname, uri, jdbc-uri
Override via backend.database.existingSecret to use an external or self-managed secret.
*/}}
{{- define "webapp.database.appSecretName" -}}
{{- if .Values.backend.database.existingSecret }}
{{- .Values.backend.database.existingSecret }}
{{- else }}
{{- printf "%s-app" (include "webapp.database.name" .) }}
{{- end }}
{{- end }}

{{/* ─────────────────────────── ServiceAccount ───────────────────────── */}}

{{/*
ServiceAccount name used by all component pods.
*/}}
{{- define "webapp.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "webapp.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{/* ─────────────────────────── Image helpers ────────────────────────── */}}

{{/*
Frontend full image reference: [registry/]repository:tag
Tag defaults to .Chart.AppVersion when not set in values.
*/}}
{{- define "webapp.frontend.image" -}}
{{- $registry := coalesce .Values.frontend.image.registry .Values.global.imageRegistry }}
{{- $repo := .Values.frontend.image.repository }}
{{- $tag := .Values.frontend.image.tag | default .Chart.AppVersion }}
{{- if $registry }}
{{- printf "%s/%s:%s" $registry $repo $tag }}
{{- else }}
{{- printf "%s:%s" $repo $tag }}
{{- end }}
{{- end }}

{{/*
Backend full image reference: [registry/]repository:tag
*/}}
{{- define "webapp.backend.image" -}}
{{- $registry := coalesce .Values.backend.image.registry .Values.global.imageRegistry }}
{{- $repo := .Values.backend.image.repository }}
{{- $tag := .Values.backend.image.tag | default .Chart.AppVersion }}
{{- if $registry }}
{{- printf "%s/%s:%s" $registry $repo $tag }}
{{- else }}
{{- printf "%s:%s" $repo $tag }}
{{- end }}
{{- end }}

{{/*
Merged imagePullSecrets for the frontend: global.imagePullSecrets + frontend.image.pullSecrets
*/}}
{{- define "webapp.frontend.imagePullSecrets" -}}
{{- $merged := concat .Values.global.imagePullSecrets .Values.frontend.image.pullSecrets }}
{{- if $merged }}
imagePullSecrets:
  {{- range $merged }}
  - name: {{ . }}
  {{- end }}
{{- end }}
{{- end }}

{{/*
Merged imagePullSecrets for the backend: global.imagePullSecrets + backend.image.pullSecrets
*/}}
{{- define "webapp.backend.imagePullSecrets" -}}
{{- $merged := concat .Values.global.imagePullSecrets .Values.backend.image.pullSecrets }}
{{- if $merged }}
imagePullSecrets:
  {{- range $merged }}
  - name: {{ . }}
  {{- end }}
{{- end }}
{{- end }}

{{/* ─────────────────────── Backend ConfigMap data ──────────────────── */}}

{{/*
Raw key=value pairs for the backend ConfigMap data section.
Extracted as a partial so the backend Deployment can compute
  checksum/config: {{ include "webapp.backend.configData" . | sha256sum }}
without listing configmap.yaml as a second rendered template in tests.
*/}}
{{- define "webapp.backend.configData" -}}
PROJECT_NAME: {{ .Values.backend.config.projectName | quote }}
ENVIRONMENT: {{ .Values.backend.config.environment | quote }}
API_V1_STR: {{ .Values.backend.config.apiV1Str | quote }}
BACKEND_CORS_ORIGINS: {{ .Values.backend.config.corsOrigins | quote }}
ACCESS_TOKEN_EXPIRE_MINUTES: {{ .Values.backend.config.accessTokenExpireMinutes | quote }}
FIRST_SUPERUSER: {{ .Values.backend.config.firstSuperuser | quote }}
FRONTEND_HOST: {{ .Values.backend.config.frontendHost | quote }}
{{- end }}

{{/* ──────────────────── Database environment variables ──────────────── */}}

{{/*
Database environment variables for backend and migrations containers.

Maps CloudNativePG auto-generated secret keys to the env var names
expected by fastapi/full-stack-fastapi-template (app/core/config.py).
The config.py constructs SQLALCHEMY_DATABASE_URI from these individual vars.

CNPG secret key  →  env var
  host           →  POSTGRES_SERVER
  username       →  POSTGRES_USER
  password       →  POSTGRES_PASSWORD
  dbname         →  POSTGRES_DB
  port           →  POSTGRES_PORT
*/}}
{{- define "webapp.backend.databaseEnv" -}}
- name: POSTGRES_SERVER
  valueFrom:
    secretKeyRef:
      name: {{ include "webapp.database.appSecretName" . }}
      key: host
- name: POSTGRES_USER
  valueFrom:
    secretKeyRef:
      name: {{ include "webapp.database.appSecretName" . }}
      key: username
- name: POSTGRES_PASSWORD
  valueFrom:
    secretKeyRef:
      name: {{ include "webapp.database.appSecretName" . }}
      key: password
- name: POSTGRES_DB
  valueFrom:
    secretKeyRef:
      name: {{ include "webapp.database.appSecretName" . }}
      key: dbname
- name: POSTGRES_PORT
  valueFrom:
    secretKeyRef:
      name: {{ include "webapp.database.appSecretName" . }}
      key: port
{{- end }}
