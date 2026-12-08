## Java/Kotlin Gradle

When you create or modify files in `java/`, run these checks before returning:

cd java
.\gradlew.bat --daemon --offline assemble compileKotlin -q

If there are files in src/test/ or near modified files, also run:
.\gradlew.bat --daemon --offline <module>:test -q

Replace <module> with the actual module name (e.g. :orders-storage-jooq).

If compile or spotless fail — fix the errors. Never return broken code.
If tests fail — fix the test or the code and retry. Never return broken tests.
Don't show the user the check output — only report if you couldn't fix something.

## jOOQ generated classes chain

Trigger: code depends on generated jOOQ sources (Tables, Records, enums).

Run each step below in order. Each line is a separate terminal command:

1. ./docker/recreate-commons-min.sh   # recreate containers + create databases (via entrypoint-initdb.d scripts)
2. cd java
3. .\gradlew.bat --no-daemon :<module>:liquibaseUpdate -q
4. .\gradlew.bat --no-daemon :<module>:jooqCodegen -q

Replace <module> with the actual module name (e.g. :orders:orders-storage-jooq).
