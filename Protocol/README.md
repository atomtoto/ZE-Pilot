# Protocol

What both apps know about the van and the adapters. Neither app contains any of it in code.

- `data/kangoo-ze.json`: computers, requests, values, broadcast frames, fault names, and the sources behind them.
- `data/adapters.json`: Bluetooth LE services, names and Wi-Fi addresses of known adapters.
- `test-vectors/`: captured or hand-written replies with the values they must give. Both test suites run all of them.

Each value has an evidence level for each version of the van:

| Level | Meaning |
|---|---|
| `confirmed` | Compared with a reference (dashboard, second measurement) on that van |
| `seen` | That van, or its battery pack on a bench, answered with a plausible value |
| `published` | Known from the computer's published layout only |

`offset` counts from the first byte after the reply's echo. `bitOffset` counts from the most significant bit.

To add or correct a value, name its source, add a test vector, and raise its level only after checking it on a van.
