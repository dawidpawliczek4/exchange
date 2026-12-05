# Writing style guide

Rules for anyone writing in this repo, the agent included: pages in `docs/`, comments in
code, commit messages. Everything in the repo is in English; the thesis text is Polish
and lives outside it.

## Write at the level of the system

- Say what a component is responsible for and what it guarantees. Do not retell how its
  code does it.
- Name a class only when it is a concept the reader needs, such as the engine, the order
  book, the ledger, the WAL or the two feeds. Controllers, adapters, config classes,
  framework plumbing and test helpers are not named.
- No file paths, package layouts or directory trees.
- No code: no snippets, no signatures, no byte layouts in a sentence.
- Ports, sizes, limits and defaults go in a table on a reference page, never inline in
  prose.
- A decision that is expensive to reverse gets an ADR in `adr/`, whether or not a page
  needs it. A justification longer than half a sentence belongs in an ADR or nowhere.
- Invariants are stated once, as a sentence, where the component is described. They are
  not re-derived on every page that touches them.

## Words

- Delete every word that carries no fact: comprehensive, robust, seamless, leverage,
  utilize, crucial, essentially, simply, ensure, note that, in order to, it is important
  to.
- No introductions, no summaries, no overview paragraphs. Start with the fact.
- No rule-of-three lists.
- No "not X but Y" contrasts.
- No bold lead-ins. Bold is for at most one warning per page.
- One identifier in backticks per sentence. A sentence that needs three is a table row.
- No parenthesis that holds a list, a path or a second sentence.
- Sentences under 25 words. Present tense, active voice; second person in procedures.
- Say `unknown` or `not yet` rather than guess.

## Editing

- Read the source before writing. Every name on a page comes from a file open in the
  session.
- Edit the paragraph, never append a clause. A page records the current state only.
- If an edit makes a page longer, a fact landed at the wrong altitude.
- Do not repeat what another page says. Link it once.
- Do not fill a section for the sake of completeness. Write one line saying what is
  omitted and why.

## Format

- Markdown tables column-aligned, headings in sentence case, no emoji.
- Code comments: none, except one line recording a decision the code cannot show. A test
  marks its given, when and then, and says where a number comes from.
- Commit messages: Conventional Commits, one line of at most 72 characters, no body.
  Name the one change that matters. Do not list several changes after commas.
