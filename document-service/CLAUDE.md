# document-service

What the service does and its calls: `README.md`. Rules: `backend-conventions`, "The document service".

## Architecture
style: layered-crud

Controller → service → repository, in packages by feature: `records`, `uploads`, `templates`, `rendering`, `storage`, `legacy`, `config`, `errors`.
