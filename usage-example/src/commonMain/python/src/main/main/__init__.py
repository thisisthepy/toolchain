"""The application module a notebook imports as `main` (pythonx-compose's `UI.ipynb`, cell 6).

The desktop window draws pythonx-compose's root state, `pythonx.compose.runtime.app_root`, which `@app`
writes (toolchain#150 M1). The UI state is the root's `remember_saveable` value, attached to the function as
`App.messages`, so a notebook reads and writes it as `main.App.messages.getValue()` / `setValue(...)`.

`drawn` records, in order, the text each root composition put on screen (`(root name, text)`). It is the live
connection check's instrument (`.github/scripts/live/m1_scenarios.py`), not part of the notebook: it tells a
recomposition with the new state, or a redeclared root, from nothing having happened.

A package rather than `main.py`: pypackpack's bundler carries the packages under `src/main/`, not
top-level modules. Only the desktop app imports it (its `main` after `Python3.initialize()`): the Android
and iOS apps carry it in the payload but bind no Compose composables into Python.
"""

from pythonx.compose.runtime import Composable, app, remember_saveable
from pythonx.compose.material3 import Text

INITIAL_MESSAGE = "Hello from Python"

drawn = []


@app
@Composable
def App() -> None:
    messages = remember_saveable(INITIAL_MESSAGE)
    # `main.App.messages`, the notebook's spelling. setattr, because the TypedPython gate (typedpythonCheck)
    # rejects assigning an attribute a function type does not declare.
    setattr(App, "messages", messages)
    text = messages.getValue()
    drawn.append(("App", text))
    Text(text)
