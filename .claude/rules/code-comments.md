# Code comments

- Every class gets a short header comment (Javadoc/JSDoc), one to three lines, saying what the class is for. That is the only comment every file has.
- A method or function gets a short doc comment only when it handles a corner case or behaves in a way its name and signature don't reveal. No `@param`/`@return` that repeat the signature.
- Inside method bodies, no comments by default. Comment only what the code cannot say: a non-obvious reason, a workaround, a constraint from outside the code (a spec rule, an external system's quirk). One line is usually enough.
- Never restate what the code does, narrate steps, or explain language or framework basics.
- No history in comments: what changed, what it used to be, which task or date. That belongs in the commit message.
- Don't imitate the comment density of surrounding code. Long existing comments are not a model to follow.
- In tests, the test name says what is proven; add a comment only for a reason that is not obvious.
