# Comments in code, configuration and scripts

These rules hold for every file: Java, TypeScript, Dart, CSS, SQL, FreeMarker, YAML, nginx files, Dockerfiles, shell scripts and tests.

- Every class gets a short header comment (Javadoc/JSDoc), one to three lines, saying what the class is for. That is the only comment every file has.
- A method or function gets a short doc comment only when it handles a corner case or behaves in a way its name and signature don't reveal. No `@param`/`@return` that repeat the signature.
- Inside method bodies, no comments by default. Comment only what the code cannot say: a non-obvious reason, a workaround, a constraint from outside the code (a spec rule, an external system's quirk). One line is usually enough.
- A configuration file or script gets a header of one to three lines only when its name and place don't say what it is for. A setting gets a comment, one or two lines, only when its value has a reason the file cannot show. How to run or use something belongs in the docs.
- Never restate what the code does, narrate steps, or explain language, framework or tool basics.
- Never repeat a rule or explanation that `docs/`, `CLAUDE.md` or a skill already has. Where it matters at that spot, refer to it: `docs/security.md rule 9`.
- A comment must be true. When you change code, check the comments that describe it, the names, paths, ports and versions in them included. Avoid naming a version unless the reason depends on it.
- No history in comments: what changed, what it used to be, which task or date. That belongs in the commit message.
- Don't imitate the comment density of surrounding code. Long existing comments are not a model to follow.
- In tests, the test name says what is proven; add a comment only for a reason that is not obvious.

Comments that a tool reads stay as they are: linter and compiler directives, `$comment` in generated JSON, a FreeMarker comment that starts a script, `COMMENT ON` in SQL.

`node scripts/check-comments.mjs` fails on a header longer than three lines. `scripts/check-comments.json` lists the headers still to shorten and the ones allowed to be longer, each with its reason; don't add to the first list.
