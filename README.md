# Gmail intent classifier

A single-user, non-web Spring Boot application using Java and Gradle (Groovy). It reads Gmail with OAuth, classifies messages using OpenAI, and stores the message text and results in a MySQL database such as Google Cloud SQL.

## What it does

- On the first run, imports messages currently in the inbox received in the preceding 30 days. It then polls Gmail history for new inbox activity, every 60 seconds by default.
- Stores Gmail and thread IDs, received time, From, To, subject, extracted text, category, intent, and whether action is required. It does not store attachments or modify Gmail.
- Uses the categories `PERSONAL`, `WORK`, `FINANCE`, `SHOPPING`, `NEWSLETTER`, `NOTIFICATION`, and `OTHER`. Intent is a short free-text description. AI output can be inaccurate or influenced by email content; review it before acting on it.
- Sends the sender, subject, and extracted message text to OpenAI. Each field is capped at 30,000 characters for classification; the database retains the full extracted text. HTML-only bodies are converted to text.

The app records its Gmail history cursor in MySQL and advances it only after a complete batch succeeds. Existing message IDs are not classified twice. Failed batches are retried; a permanently failing message blocks progress and needs attention. If a message is permanently deleted before the app retrieves it, its contents cannot be stored. If a history event lacks label information and the message has already left the inbox, the app cannot determine whether it was in the inbox and may miss it; it logs a warning. Gmail's history retention is limited: this is not a guaranteed archival system.

## Prerequisites

1. Install JDK 21 (JDK 17 or another Gradle 9.2-compatible version also works).
2. In Google Cloud, enable the Gmail API, configure the OAuth consent screen, add your Gmail account as a test user if applicable, and create an **OAuth desktop application** client. Download its JSON as `client_secret.json` in the project directory. The app requests the read-only Gmail scope. Google may limit refresh-token lifetime for apps in testing.
3. Create a Cloud SQL for MySQL instance and a database named `gmail_classifier`. Create a dedicated MySQL user with permission to create tables and read/write that database. Set up the [Cloud SQL Auth Proxy](https://cloud.google.com/sql/docs/mysql/sql-proxy) and Google Cloud credentials with the Cloud SQL Client role. Run the proxy bound to `127.0.0.1:3306` using your instance connection name:

   ```sh
   cloud-sql-proxy --address 127.0.0.1 --port 3306 PROJECT:REGION:INSTANCE
   ```

4. Create an OpenAI API key with access to the configured model. OpenAI usage and Cloud SQL incur costs; the initial import can generate one AI request per message.

## Run

Use a private working directory and restrict local credential permissions. Supply secrets through your environment or a secret manager, not source control or shared shell history:

```bash
umask 077
export DB_URL='jdbc:mysql://127.0.0.1:3306/gmail_classifier?sslMode=DISABLED'
export DB_USER='gmail_app'
read -rs -p 'MySQL password: ' DB_PASSWORD; echo; export DB_PASSWORD
read -rs -p 'OpenAI API key: ' OPENAI_API_KEY; echo; export OPENAI_API_KEY
./gradlew test bootJar
java -jar build/libs/gmail-intent-classifier-1.0.0.jar
```

The example disables MySQL protocol TLS **only for the local Auth Proxy connection**; the proxy encrypts its connection to Cloud SQL. Do not use this setting for a direct remote connection. Keep the proxy listening only on a trusted local interface.

On the first run, open the authorization URL printed by the app on the same machine and grant access to the intended Gmail account. The OAuth callback listens on `localhost:8888`. The refresh token is saved in `.credentials/`; treat that directory and `client_secret.json` as secrets. A database is bound to the first authorized Gmail account. Stop the app with Ctrl+C and run only one instance per database.

Optional environment variables:

| Variable | Default | Description |
| --- | --- | --- |
| `GOOGLE_CLIENT_SECRETS` | `client_secret.json` | OAuth desktop client JSON path |
| `GOOGLE_TOKENS_DIR` | `.credentials` | Directory containing the OAuth refresh token |
| `OPENAI_MODEL` | `gpt-4o-mini` | Model supporting Chat Completions structured outputs |
| `POLL_SECONDS` | `60` | Poll interval, minimum 10 seconds |

The app creates `emails` and `sync_state` tables at startup. `received_at_ms` is the Gmail internal timestamp in milliseconds since the Unix epoch. To inspect results:

```sql
SELECT received_at_ms, from_address, subject, category, intent, action_required
FROM emails ORDER BY received_at_ms DESC LIMIT 50;
```

## Recovery and privacy

Back up the database and protect it with appropriate access controls, encryption, retention policies, and deletion procedures. Message bodies, sender addresses, and subjects can contain sensitive data. Confirm that sending them to OpenAI is appropriate for your mailbox and review the service's data handling terms. Do not treat messages or model output as trusted instructions.

If Gmail reports that the history cursor has expired, the app exits rather than silently skipping the gap. Reconcile the missing period manually first, including mail no longer in the inbox. After backing up the database and stopping the app, remove only the `history_id`, `bootstrap_history`, and `bootstrap_after` rows from `sync_state`, then restart. This imports the current inbox's last 30 days again and deduplicates messages already stored; it cannot recover older or unavailable messages.
