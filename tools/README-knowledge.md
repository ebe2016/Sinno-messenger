# Knowledge for the AI (ver006)

The AI answers from the FULL text of svt.ac.tz. Sources, all plain text, fetched by the app (raw GitHub URLs,
refreshed every 30 min) from the public repo `ebe2016/sinno-messenger-releases`, folder `knowledge/`:

- `svt-site.txt` – every public page of svt.ac.tz EXCEPT the timetable page; it contains NO session dates and no database rows
  (A059: session dates and course records come only from the live copy; built by `tools/build_knowledge.py`;
  a copy also ships inside the APK as `app/src/main/assets/knowledge/svt-site.txt`).
- `extra.txt` – add any text block here (e.g. the Dec 14 tax audit training agenda read from a picture).
  Just append text under a heading and commit; no app update is needed.

The app also downloads a live copy of the site's public course and timetable records.
