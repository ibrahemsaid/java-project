# Inventory Management System

![Java](https://img.shields.io/badge/Java-21-orange)
![JavaFX](https://img.shields.io/badge/JavaFX-21.0.6-blue)
![MySQL](https://img.shields.io/badge/MySQL-8.4-00758F)
![Build](https://img.shields.io/badge/Build-Maven%20Wrapper-C71A36)
![Tests](https://img.shields.io/badge/Tests-JUnit%205-25A162)

A role-based **JavaFX desktop application** for managing a single-warehouse inventory: products and categories, point-of-sale invoicing, an auditable stock ledger, management reports, and a live dashboard — backed by MySQL and built around a strict layered architecture.

> Built as a university team project by 8 students. See [Team](#team) for who owned which module.

---

## Table of Contents

- [Highlights](#highlights)
- [Features](#features)
- [Architecture](#architecture)
- [Data Model](#data-model)
- [Technology Stack](#technology-stack)
- [Getting Started](#getting-started)
- [Usage](#usage)
- [Testing](#testing)
- [Project Structure](#project-structure)
- [Design Decisions](#design-decisions)
- [Known Limitations and Roadmap](#known-limitations-and-roadmap)
- [Team](#team)

---

## Highlights

- **Transactional sales.** A sale, its line items, the stock decrement, and the matching stock-ledger entries are committed atomically — or rolled back entirely.
- **Concurrency-safe stock.** Products are locked with `SELECT ... FOR UPDATE` in a deterministic order, preventing overselling and deadlocks under concurrent checkouts.
- **Price-change protection.** The price a cashier confirmed is compared with the current price at commit time; a mismatch aborts the sale instead of silently charging a different amount.
- **Immutable audit trail.** Every stock change is recorded with the before/after balance, the responsible user, a reason, and an optional sale reference. Database `CHECK` constraints enforce that the ledger arithmetic is consistent.
- **Historical accuracy.** Invoice lines snapshot the product name, code, and unit price at sale time, so later edits never rewrite history.
- **Defense-in-depth authorization.** Role checks are enforced in the UI, the service layer, and (for invoice visibility) the SQL layer.
- **Strong credential storage.** Passwords are hashed with PBKDF2-HMAC-SHA256 (600,000 iterations, per-password random salt) and compared in constant time.
- **Responsive UI.** Database work runs on a bounded background executor so the JavaFX thread never blocks.

---

## Features

### Role-based access

The system has two roles. Self-service registration always creates `USER` accounts; `ADMIN` accounts are provisioned out-of-band (see [Creating an administrator](#creating-an-administrator)).

| Capability | `USER` | `ADMIN` |
|---|:---:|:---:|
| Sign in / register | ✅ | ✅ |
| Dashboard (products, categories, invoices) | ✅ | ✅ |
| Dashboard low/out-of-stock alerts and recent stock movements | — | ✅ |
| Browse, search, filter products and categories | ✅ | ✅ |
| Create / edit / delete products and categories | — | ✅ |
| Create sales and view invoices | ✅ (own invoices only) | ✅ (all invoices) |
| Adjust stock and view the stock ledger | — | ✅ |
| View users (read-only list with role filter and details) | — | ✅ |
| Reports | — | ✅ |

### Modules

| Module | What it does |
|---|---|
| **Authentication** | Login and registration with validated usernames (3–64 characters; letters, digits, `.`, `_`, `-`) and passwords (8–128 characters). |
| **Dashboard** | KPI cards (products, categories, invoices, sales amount), the five most recent invoices, and — for admins — low/out-of-stock counts and the five most recent stock movements. |
| **Products** | Paginated catalog with text search, category filter, and stock-status filter (`IN STOCK`, `LOW STOCK`, `OUT OF STOCK`). Creating a product with opening stock automatically records an initial receipt in the ledger. |
| **Categories** | Paginated, searchable management. Deleting a category that still has products is blocked with a clear error. |
| **Sales & Invoices** | Multi-line checkout with stock validation, confirmed-price protection, and invoice history with line-item detail. |
| **Stock Movements** | Admin-only ledger with date filtering and manual stock adjustments that require a reason (max. 255 characters). |
| **Reports** | Sales summary (total sales, invoice count, average invoice) for a date range, full inventory report, stock-movement report for a date range, and a low/out-of-stock report. |
| **Users** | Admin-only, read-only user directory with role filter and detail panel. |

---

## Architecture

The application follows a classic layered architecture with constructor-based dependency injection wired in `App.java`.

```mermaid
flowchart TD
    V["View layer<br/>FXML + CSS"] --> C["Controllers<br/>JavaFX controllers, session handling,<br/>background tasks"]
    C --> S["Services<br/>business rules, validation,<br/>authorization, transactions"]
    S --> D["DAOs<br/>JDBC persistence (prepared statements)"]
    D --> DB[("MySQL 8.4<br/>inventory_management")]
    S -.-> M["Models<br/>Product, Sale, StockMovement, ..."]
    D -.-> M
    U["Utilities<br/>DatabaseConnection, PasswordHasher,<br/>Pagination and Filter components"] -.-> C
    U -.-> D
```

**Layer responsibilities**

| Layer | Package | Responsibility |
|---|---|---|
| View | `resources/com/inventory/view`, `css` | FXML screens and stylesheets. |
| Controller | `com.inventory.controller` | UI event handling, navigation, session (`AuthenticatedSession`), and asynchronous task orchestration. |
| Service | `com.inventory.service` | Business rules, input validation, role checks, and transaction boundaries. |
| DAO | `com.inventory.dao` | All SQL, via JDBC `PreparedStatement`s. Accepts an externally managed `Connection` so services can compose several DAO calls into one transaction. |
| Model | `com.inventory.model` | Plain domain objects and report row records. |
| Util | `com.inventory.util` | Database connection factory, password hashing, reusable pagination and product-filter UI components. |

**Concurrency model.** `BackgroundTaskExecutor` is a shared, bounded thread pool (4 workers, 16 queued tasks). `LatestTaskRunner` sits on top of it so that rapid repeated requests (for example, typing in a search box or changing a date range) keep the UI showing the result of the most recent request.

---

## Data Model

Six InnoDB tables, `utf8mb4` / `utf8mb4_0900_ai_ci`, designed for a single warehouse.

```mermaid
erDiagram
    USERS ||--o{ SALES : records
    USERS ||--o{ STOCK_MOVEMENTS : performs
    CATEGORIES ||--o{ PRODUCTS : classifies
    PRODUCTS ||--o{ SALE_ITEMS : "sold as"
    PRODUCTS ||--o{ STOCK_MOVEMENTS : "changes in"
    SALES ||--|{ SALE_ITEMS : contains
    SALES |o--o{ STOCK_MOVEMENTS : "referenced by"

    USERS {
        bigint id PK
        varchar username UK
        varchar password_hash
        varchar role
        timestamp created_at
    }
    CATEGORIES {
        bigint id PK
        varchar name UK
    }
    PRODUCTS {
        bigint id PK
        varchar name
        varchar code UK
        bigint category_id FK
        decimal purchase_price
        decimal selling_price
        int quantity
        int minimum_stock
    }
    SALES {
        bigint id PK
        bigint user_id FK
        datetime sale_date
        decimal total_amount
    }
    SALE_ITEMS {
        bigint id PK
        bigint sale_id FK
        bigint product_id FK
        varchar product_name
        varchar product_code
        int quantity
        decimal unit_price
        decimal subtotal
    }
    STOCK_MOVEMENTS {
        bigint id PK
        bigint product_id FK
        bigint user_id FK
        varchar movement_type
        int quantity_change
        int quantity_before
        int quantity_after
        varchar reason
        bigint reference_sale_id FK
        timestamp created_at
    }
```

**Integrity rules enforced by the database**

- All foreign keys use `ON DELETE RESTRICT` / `ON UPDATE CASCADE`, so history can never be orphaned.
- Money uses `DECIMAL(12,2)`; prices, totals, and stock are constrained to be non-negative; sale-item quantities must be positive.
- `sale_items.subtotal` must equal `ROUND(quantity * unit_price, 2)`.
- Stock movements are limited to `RECEIPT`, `ISSUE`, `ADJUSTMENT`, `SALE`, `RETURN`; the sign of `quantity_change` must match the movement type, and `quantity_after = quantity_before + quantity_change`.

Full rationale: [`docs/database-design.md`](docs/database-design.md) · Script usage: [`database/README.md`](database/README.md)

---

## Technology Stack

| Area | Technology |
|---|---|
| Language | Java 21 (LTS), with JPMS (`module-info.java`) |
| UI | JavaFX 21.0.6, FXML, CSS |
| Database | MySQL 8.4 via JDBC (MySQL Connector/J 9.2.0) |
| Build | Maven (via the bundled Maven Wrapper — no Maven install needed) |
| Testing | JUnit 5.12.2, Maven Surefire 3.5.3 |

---

## Getting Started

### Prerequisites

- **JDK 21** (`java -version` should report 21)
- **MySQL Server 8.4** and the `mysql` command-line client on your `PATH`
- **Git**
- A MySQL account allowed to create databases and tables

### 1. Clone the repository

```bash
git clone https://github.com/ibrahemsaid/java-project.git
cd java-project
```

### 2. Create the database

Run from the project root. You will be prompted for the MySQL password.

```bash
mysql -u YOUR_MYSQL_USER -p < database/schema.sql
```

Optionally load a small fictional catalog (3 categories, 4 products). Run this **once**, against a fresh schema only:

```bash
mysql -u YOUR_MYSQL_USER -p < database/sample-data.sql
```

> **Fresh install vs. upgrade.** `schema.sql` already contains the `sale_items` snapshot columns. Do **not** run `database/migrations/002_add_sale_item_product_snapshots.sql` on a fresh install — it is only for databases created from an older schema.

### 3. Configure the connection

Copy the example file and edit your local copy:

```bash
# macOS / Linux
cp config/db.properties.example config/db.properties
```
```powershell
# Windows (PowerShell)
Copy-Item config\db.properties.example config\db.properties
```

```properties
db.url=jdbc:mysql://localhost:3306/inventory_management?useSSL=false&serverTimezone=Africa/Cairo
db.username=YOUR_MYSQL_USERNAME
db.password=YOUR_MYSQL_PASSWORD
```

`config/db.properties` is git-ignored — never commit credentials. The application resolves this path relative to the **working directory**, so always launch it from the project root.

### 4. Build and run

```bash
# macOS / Linux
./mvnw clean compile
./mvnw javafx:run
```
```powershell
# Windows
.\mvnw.cmd clean compile
.\mvnw.cmd javafx:run
```

---

## Usage

1. On the login screen, choose **Register** to create an account. Self-registration always produces a `USER`.
2. Sign in. The navigation menu adapts to your role.

### Creating an administrator

There is intentionally no in-app workflow for creating admins. The safest way to provision one is to register a normal account first (so its password is hashed by the application's `PasswordHasher`) and then promote it in MySQL:

```sql
UPDATE inventory_management.users
SET role = 'ADMIN'
WHERE username = 'your_username';
```

Sign out and sign in again for the new role to take effect. Never insert plaintext passwords into `password_hash`.

---

## Testing

```bash
./mvnw test          # Windows: .\mvnw.cmd test
```

The default suite (70+ JUnit 5 tests across DAO, service, controller, and UI layers) is **database-independent** — it never connects to MySQL. JavaFX UI tests run in separate forked JVMs because the JavaFX runtime cannot be restarted after `Platform.exit()`.

Tests tagged `database-integration` (for example, the end-to-end sale workflow) are **opt-in**, because they insert and delete real rows. They require a disposable database whose name ends in `_test`, a matching `config/db.properties`, and the dedicated Maven profile:

```bash
./mvnw -Pdatabase-integration-tests -Dsale.integration.database=inventory_management_test test
```

Read [`TESTING.md`](TESTING.md) before running these, and never point them at data you need to keep.

---

## Project Structure

```text
.
├── config/                      # db.properties.example (copy to db.properties)
├── database/
│   ├── schema.sql               # canonical schema (MySQL 8.4)
│   ├── sample-data.sql          # optional fictional catalog
│   ├── migrations/              # upgrade-only scripts for older databases
│   └── README.md
├── docs/
│   └── database-design.md       # tables, constraints, rationale
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   ├── module-info.java
│   │   │   └── com/inventory/
│   │   │       ├── App.java                 # entry point and dependency wiring
│   │   │       ├── controller/              # JavaFX controllers, session, task runners
│   │   │       ├── service/                 # business logic and authorization
│   │   │       ├── dao/                     # JDBC data access
│   │   │       ├── model/                   # domain models and report rows
│   │   │       └── util/                    # DB connection, hashing, UI components
│   │   └── resources/com/inventory/
│   │       ├── view/                        # FXML screens
│   │       └── css/                         # stylesheets
│   └── test/java/com/inventory/             # unit, UI, and integration tests
├── TESTING.md
├── mvnw / mvnw.cmd              # Maven Wrapper
└── pom.xml
```

---

## Design Decisions

**Why transactions live in the service layer.** DAOs accept an external `Connection`, and services own `setAutoCommit(false)` / `commit()` / `rollback()`. This lets a sale touch four tables atomically while each DAO stays small and single-purpose.

**Pessimistic locking with ordered acquisition.** `createSale` sorts requested products by ID (`TreeMap`) and locks them in that order, which removes the classic deadlock where two checkouts lock the same products in opposite order.

**Snapshots over joins for history.** Product name, code, and unit price are copied onto each invoice line. Renaming or repricing a product afterward cannot change what an old invoice says. Rows predating the snapshot columns stay `NULL` rather than being back-filled with possibly wrong data.

**Ledger as the source of truth for stock changes.** Stock is never changed without a corresponding `stock_movements` row, written in the same transaction, and the database itself rejects inconsistent balances.

**Authorization in depth.** `AuthenticatedSession` validates its own role at construction. Services call `requireAdmin` before privileged operations. For invoices, the DAOs add `WHERE sales.user_id = ?` for non-admins, so even a service-layer mistake cannot leak another user's data.

**Credentials.** PBKDF2WithHmacSHA256, 600,000 iterations, 16-byte random salt, versioned hash format (`pbkdf2-sha256$v1$...`) so parameters can be upgraded later, bounds-checked parsing of stored hashes, `MessageDigest.isEqual` for constant-time comparison, and password arrays zeroed after use.

---

## Known Limitations and Roadmap

- Single-warehouse design; there is no warehouse dimension.
- No in-app administrator provisioning or user management beyond read-only viewing.
- No void/refund workflow, discounts, taxes, or invoice printing/export.
- Roles are free-form strings in the database (validated to `ADMIN` / `USER` in the application).
- Reports are on-screen only (no CSV/PDF export).
- Ideas for next steps: user management and deactivation, returns (`RETURN` movements are already supported by the schema), report export, soft-delete/void for invoices, and a CI pipeline running the database-independent suite.

---

## Team

| Member | Responsibility |
|---|---|
| Farida Yasser Ahmed | Dashboard and main window |
| Ahmed Saeed Gaber | Database & architecture, testing, final integration |
| Habiba Moussa Guma | Sales & invoices |
| Ahmed Hassan Mohamed | Reports |
| Belal Mohamed Abdulkader | Login & users |
| Heba Ahmed Mostafa | Stock movements |
| Ibrahim Said Ibrahim | Query features (search, filter, pagination) and authorization |
| Sarah Sobhi Elsayed | Products & categories |

---

## Project Reference

[github.com/ibrahemsaid/java-project](https://github.com/ibrahemsaid/java-project)
