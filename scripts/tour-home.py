#!/usr/bin/env python3
"""Prepara la cartella per il giro guidato, che fa gli screenshot e il video del README.

Come smoke-home.py, ma con un negozio inventato in inglese abbastanza grande da
riempire griglie, grafici e diagramma. I dati sono sempre gli stessi: stesse
immagini a ogni giro. Il secondo argomento è il tema, light o dark.

    DEER_CLIENT_HOME=$(python3 scripts/tour-home.py build/tour dark) \\
        ./gradlew :app-desktop:uiSmoke -PsmokeArgs=tour -PsmokePng=build/tour/shots
"""
import datetime
import json
import pathlib
import random
import sqlite3
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "build/tour").resolve()
theme = sys.argv[2] if len(sys.argv) > 2 else "light"
config = root / "home" / "config"
config.mkdir(parents=True, exist_ok=True)
db = root / "shop.db"
db.unlink(missing_ok=True)

rnd = random.Random(7)
CUSTOMERS = [
    ("Ada Moreau", "London", "United Kingdom"), ("Grace Lindqvist", "New York", "United States"),
    ("Alan Whitfield", "Manchester", "United Kingdom"), ("Hedy Baumann", "Vienna", "Austria"),
    ("Linus Virtanen", "Helsinki", "Finland"), ("Margaret Doyle", "Boston", "United States"),
    ("Edsger de Wit", "Rotterdam", "Netherlands"), ("Barbara Okafor", "Lagos", "Nigeria"),
    ("Katherine Reyes", "Madrid", "Spain"), ("Donald Fischer", "Berlin", "Germany"),
    ("Radia Costa", "Lisbon", "Portugal"), ("Tim Laurent", "Geneva", "Switzerland"),
    ("Frances Marino", "Milan", "Italy"), ("Dennis Clarke", "Dublin", "Ireland"),
    ("Annie Dubois", "Paris", "France"), ("Ken Nakamura", "Osaka", "Japan"),
]
CATEGORIES = ["Coffee", "Tea", "Brewing", "Mugs", "Gifts"]
PRODUCTS = [
    ("Ethiopia Guji 250 g", 1, 14.5), ("Colombia Huila 250 g", 1, 12.9), ("House espresso 1 kg", 1, 29.0),
    ("Sencha 100 g", 2, 11.0), ("Earl Grey 100 g", 2, 8.5), ("Pour-over kettle", 3, 64.0),
    ("Hand grinder", 3, 89.0), ("Paper filters, 100", 3, 6.5), ("Stoneware mug", 4, 18.0),
    ("Travel cup", 4, 24.0), ("Tasting box", 5, 39.0), ("Gift card", 5, 50.0),
]
STATUS = ["shipped"] * 6 + ["paid"] * 3 + ["pending"] * 2 + ["returned"]
with sqlite3.connect(db) as c:
    c.executescript("""
        CREATE TABLE customers (id INTEGER PRIMARY KEY, name TEXT NOT NULL, city TEXT, country TEXT, credit REAL DEFAULT 0);
        CREATE TABLE categories (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
        CREATE TABLE products (id INTEGER PRIMARY KEY, category_id INTEGER REFERENCES categories(id), name TEXT NOT NULL, price REAL);
        CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id), status TEXT, amount REAL, created_at TEXT);
        CREATE TABLE order_items (id INTEGER PRIMARY KEY, order_id INTEGER REFERENCES orders(id),
            product_id INTEGER REFERENCES products(id), quantity INTEGER, price REAL);
        CREATE INDEX orders_customer ON orders(customer_id);
        CREATE VIEW totals AS SELECT c.name, ROUND(SUM(o.amount), 2) AS total FROM customers c JOIN orders o ON o.customer_id = c.id GROUP BY c.name;
    """)
    c.executemany("INSERT INTO customers (name, city, country, credit) VALUES (?, ?, ?, ?)",
                  [(*row, None if i == 6 else round(rnd.uniform(5, 95), 1)) for i, row in enumerate(CUSTOMERS)])
    c.executemany("INSERT INTO categories (name) VALUES (?)", [(name,) for name in CATEGORIES])
    c.executemany("INSERT INTO products (name, category_id, price) VALUES (?, ?, ?)", PRODUCTS)
    start = datetime.datetime(2026, 1, 2, 9, 0)
    for order in range(1, 1201):
        customer = min(int(rnd.triangular(1, len(CUSTOMERS) + 1, 2)), len(CUSTOMERS))
        items = [(rnd.randrange(len(PRODUCTS)), rnd.randint(1, 3)) for _ in range(rnd.randint(1, 4))]
        amount = round(sum(PRODUCTS[p][2] * n for p, n in items), 2)
        when = start + datetime.timedelta(hours=order * 6, minutes=rnd.randrange(300))
        c.execute("INSERT INTO orders (customer_id, status, amount, created_at) VALUES (?, ?, ?, ?)",
                  (customer, rnd.choice(STATUS), amount, when.isoformat(" ", "minutes")))
        c.executemany("INSERT INTO order_items (order_id, product_id, quantity, price) VALUES (?, ?, ?, ?)",
                      [(order, p + 1, n, PRODUCTS[p][2]) for p, n in items])

connection = {
    "id": "tour-dev", "name": "Shop (local)", "driverId": "sqlite", "host": "", "port": 0,
    "database": str(db), "user": "", "customUrl": "", "properties": {}, "environment": "DEV",
    "folder": "Coffee shop", "readOnly": False, "autoCommit": False, "savePassword": False,
}
(config / "connections.json").write_text(json.dumps({"format": 1, "connections": [connection]}, indent=1),
                                         encoding="utf-8")
(config / "settings.json").write_text(json.dumps({"language": "en", "theme": theme}), encoding="utf-8")
print(root / "home")
