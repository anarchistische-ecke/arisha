# Registry navigation — 2 October 2026

The Address/UUTE and Device tables now share keyboard cell navigation. Native
table semantics, row checkboxes and labelled open buttons remain available.
Only focused table cells receive spreadsheet shortcuts; native controls keep
their own keyboard behavior.

| Key | Action |
| --- | --- |
| Arrow keys | Move one cell, retaining the column when moving vertically |
| Page Up / Page Down | Move by the visible row count within the loaded server page |
| Home / End | First / last cell of the row |
| Ctrl+Home / Ctrl+End | First / last cell of the loaded page |
| Enter | Open the row's detail panel |
| Space | Toggle row selection once; holding the key does not repeat selection |
| Escape in a detail panel | Close it and return focus |

Server pages still use the labelled Previous/Next controls. Navigation keys do
not silently fetch another page or change the active filter. A bounded table
viewport keeps the header, selection column and primary identity visible while
scrolling. The focused cell has a visible outline; its logical column follows
personal column ordering. Empty/loading rows do not receive cell tab stops.

Detail panels are native modal dialogs. The browser keeps focus inside the
panel and makes the background inert; Escape, the close button and backdrop
click close the panel. Closing or cancelling a pending detail restores its
opener. An opening from a selected-record review returns to that button, while
an opening from the table returns to its cell.

Opening device readings retains the registry DOM. Returning goes directly to
the registry, restoring the cell, horizontal/vertical table scroll and document
position. Filters, sort, column layout, cursor page and selection stay intact;
returning does not refetch the registry or reapply a default saved view. The
readings page initially focuses its return button.

Verification covers movement/boundaries, key repeats/native controls, logical
column restoration and an external opener. A registry integration test covers
readings return with filters/selection and both scroll offsets. Chromium covers
both real fixture registries, dialog focus/Shift+Tab/Escape, native checkbox
behavior and a 50-row browser fixture with a real disposable-backend detail,
frozen identity, horizontal/vertical movement and readings return without list
requests. The long browser fixture makes no database writes.

This is part of work package 6, not full workspace acceptance. Reference/date
filters, the full reviewed Sheet-compatible identity/column groups, overview
summaries and broader read-only source snapshot ingestion remain open. The
production UUTE registry still depends on reviewed runtime import. No mapping
approval, source-write capability or wider ingestion is enabled by this change.
