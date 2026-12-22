---
"ftw-webapp": patch
---

Close the launch read of the cached snapshot once it is done, so it never holds up an upgrade of the app's local database.
