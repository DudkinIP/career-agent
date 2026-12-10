# Deploy CareerAgent to Amvera

This deployment uses one Amvera Docker application and one managed PostgreSQL service. The app serves the Telegram Mini App and runs the Telegram bot in the same process. Do not deploy multiple app replicas with the same bot token.

## 1. Create the services

1. Create a PostgreSQL service in Amvera. Choose PostgreSQL 17 and keep the application and database in the same region.
2. Create a Docker application. In its Repository tab, connect the public GitHub repository `DudkinIP/career-agent` and select the `master` branch. Follow Amvera's displayed GitHub webhook instructions; the webhook secret is entered directly in the provider dashboards and must not be shared in chat.
3. Choose an application size with at least 512 MB RAM. The Docker build uses the repository's `Dockerfile`; `amvera.yaml` configures the HTTP container port.
4. In the application settings, enable an Amvera domain with HTTPS.

## 2. Configure application variables

Set these in the application's Variables section. Store passwords and API tokens as secrets.

| Variable | Value |
| --- | --- |
| `SERVER_ADDRESS` | `0.0.0.0` |
| `PORT` | `8080` |
| `DB_URL` | `jdbc:postgresql://<internal-postgres-domain>:5432/<database-name>` |
| `DB_USER` | PostgreSQL username |
| `DB_PASSWORD` | PostgreSQL password (secret) |
| `TELEGRAM_BOT_TOKEN` | Bot token (secret) |
| `TELEGRAM_CHAT_ID` | Your numeric Telegram chat ID; this owner account gets unlimited searches |
| `TELEGRAM_PUBLIC_BETA` | `true` to let anyone use the beta; the app applies its built-in request limit |
| `AI_ENABLED` | `true` |
| `AI_API_KEY` | AI provider key (secret) |
| `AI_MODEL` | Model name from the AI provider |
| `TAVILY_API_KEY` | Tavily key (secret) |

Use the internal PostgreSQL domain shown in the database service's Amvera dashboard (typically `cnpg-<database-project>-rw`). Do not expose PostgreSQL publicly for the app connection.

Optional variables: `HH_ACCESS_TOKEN` and `HH_USER_AGENT` for the HeadHunter source; `TELEGRAM_ALLOWED_CHAT_IDS` to restrict access instead of public beta; `AI_BASE_URL` and `TAVILY_BASE_URL` to use alternate providers.

## 3. Deploy and configure Telegram

Deploy the application and check its build and runtime logs. Liquibase creates the schema on first startup. Open the HTTPS domain plus `/miniapp/index.html`, for example `https://<app-domain>/miniapp/index.html`.

Set the Telegram bot's Main Mini App URL in BotFather to that exact HTTPS address. Then open the Mini App in Telegram and complete its first-run profile setup.

## Data migration

The new PostgreSQL service starts empty. Back up the local PostgreSQL database and restore it to the managed database before switching users if existing profiles, search history, or beta request counts must be preserved. Never commit database backups or real environment files to GitHub.

## Security and operations

- Keep API keys, bot tokens, and database credentials in Amvera secrets, not GitHub.
- Keep a single running bot instance for each Telegram bot token.
- Review the Amvera usage dashboard and configure spending limits before leaving the beta running continuously.
