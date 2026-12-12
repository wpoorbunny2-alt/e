ChessSMP 2.0.0 — Paper 1.21.11 / Java 21

This is a Paper plugin source project. It targets the Paper 1.21.11 API and Java 21.
The Paper API is declared as compileOnly because Paper supplies it when the plugin runs.

BUILD
- Install JDK 21 and Gradle 8.14 or newer compatible Gradle 8.x.
- Run: gradle --no-daemon clean build
- Output: build/libs/ChessSMP-2.0.0.jar

GITHUB ACTIONS BUILD
- Upload the contents of this folder to a GitHub repository.
- Open Actions, select 'Build ChessSMP for Paper 1.21.11', and run the workflow.
- Download the ChessSMP-Paper-1.21.11 artifact.

INSTALL
- Back up your server.
- Put ChessSMP-2.0.0.jar in the Paper server's plugins folder.
- Restart Paper 1.21.11 and inspect the server console for load errors.
- The resource pack is separate and must be distributed to players separately.

IMPORTANT VERIFICATION NOTE
The project configuration is pinned to Paper API 1.21.11 and Java 21. The source has not
been compiled in this environment because the Paper Maven repository could not be reached.
A successful Gradle build and a live Paper server test are still required before treating
this as a verified release. If the build reports an error, use the first compiler error
from the Actions log to identify the needed source change.
