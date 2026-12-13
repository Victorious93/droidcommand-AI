# Installed VictorSMS identity host checks

Use the [full draft-only host runner](../README.md). It compiles the
real receiver pairing reader and local owner writer, not the historical stub
in this directory. The doubles model Android package identity and lifecycle;
they do not validate real OS signing, Binder, or phone behavior.

Never include this directory in the Android fixture or production build.
