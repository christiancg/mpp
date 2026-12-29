# User accounts example

A project with sign-up, sign-in with email and password, sessions, sign-in throttling, password reset by email and sign
in with Google, laid out as a mirror directory so `--push` deploys it:

```bash
java -jar mpp.jar --push examples/auth --project shop
```

In VS Code, pulling an empty project into this directory and running **MPP: Push** deploys it the same way.

[docs/recipes.md](../../docs/recipes.md#users-and-sign-in) explains each part, what to set in `resources/` and the two
secrets to save, and `test_utils/test_examples.py` runs every flow against it.
