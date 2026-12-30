# Protocol

What both apps know about the van and the adapters. Requests, positions, scales, names and fault texts are only here.

The code of both apps refers to some values by their id, and to raw states of `charge.mode`, `charge.status`, `charge.plug` and `vehicle.key` to tell whether the van is charging, plugged in or on. To change one of those, change the code of both apps too.

- `data/kangoo-ze.json`: computers, requests, values, broadcast frames, fault names, and the sources behind them. `twins` are values two computers report: the apps show the first of the two, and both only when they differ by more than `tolerance`.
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
