# Questionnaires on the watch

An agent can put several questions on one page with buttons and show it in the thread with T3 Code's `html_render`. In T3 Code
you click the answers together and paste a line into the chat. On the watch, T3 Watch reads the questions from the same page and
asks them itself: one to a screen, swipe to go on or back, and at the end all answers go out as one message. That message is the
line the page would have made, so the agent needs to know nothing about the watch.

The page needs no special layout, only these attributes:

| On the page | Means |
| --- | --- |
| `<button data-n="db" data-v="SQLite">` | The choice "SQLite" for the question with id `db`. The button's text is shown, the value is sent. |
| `data-m="1"` on a choice | Several choices can apply. Without it one tap answers the question and the watch goes on to the next. |
| `<input data-n="db">` | The question also takes an answer of your own, which the watch lets you speak or type. |
| `<button data-k="0">` | Plays sound `0`. In one element with a choice it belongs to that choice. |
| Buttons with different `data-v` and the same text | Marks beside items ("odd"), as many as apply. With `class="pk"` they are ordinary choices instead ("Pick"), named by the text beside them. |
| `var L="Answers",P=…` or `'Answers: '+x.join(…)` in a script | What the message starts with. |

What belongs to a question is the largest element with only that question's buttons in it. Its heading (`h1` to `h6`, or
`class="t"`) is the question, other text the explanation. Sound files do not come along with a page,
so sounds travel in a PNG picture that does: a chunk of type `auDi` per sound, holding its name, a zero byte and the Ogg or MP3 file.

```html
<section>
  <h3>Which database should the demo use?</h3>
  <p>SQLite needs no server.</p>
  <button class="pk" data-n="db" data-v="SQLite">SQLite</button>
  <button class="pk" data-n="db" data-v="Postgres">Postgres</button>
  <input data-n="db" placeholder="or write your own">
</section>
```

Pictures on a page, and sounds outside its questions, stay on the phone; the watch says so and opens the thread there. A page
without such buttons shows as its title only. The reader is `Questionnaire.kt` in `core/`.

For one to four short questions an agent is better off with its own question tool: the watch alerts you to those and shows them
in the same way.
