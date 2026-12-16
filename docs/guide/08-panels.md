# 8. Panels and presets

[← Run mode](07-run-mode.md) · [Guide](README.md) · **Panels and presets** · [The Network tab →](09-network.md)

**Panels** are pages of controls and meters for the people who live in the house: a volume fader per room, a mute
button, the doorbell, the wake-word switch. They work on a phone, a tablet on the wall, or a laptop, at
`http://<hub>:8361/` → **Panels** (or in Home Assistant's sidebar).

![A Panels page: presets, a volume fader, mute, the doorbell, the ducking depth, the wake word, what the assistant heard, two meters](../images/panels.png)

<img src="../images/panels-phone.png" alt="The same page on a phone" width="300" align="right">

## Using a page

- The **pages** are listed on the left (across the top on a phone). Pick one.
- **Faders**, **toggles**, **selects** and **buttons** change the running design at once; the change stays (and Home
  Assistant sees it). A **text** item shows a value, such as what the voice assistant last heard.
- **Meters** show levels live; *2 reporting* counts the meters on the page that get a level.
- **Presets** (*Evening 3 s*, *Party 1 s*) are at the top: press one to recall it, fading the controls to its values
  over its fade time.
- *live* next to the page's name means the page is connected to the hub (*no live link* when it is not).

<br clear="right">

## Making a page

![Editing a page: the page on the left, the controls of the deployed design on the right](../images/panels-edit.png)

1. **＋ New page**, then **Edit page**.
2. Type the page's name at the top.
3. On the right, **Controls of the deployed design** lists every control and meter by block, with a filter box. Press
   **＋** next to one, or drag it onto the page (dropping it on an item puts it before that item).
4. Drag items on the page to reorder them.
5. Press **⚙** on an item to set its **label**, its **widget**, its **size** (half or full width) and, for a fader,
   its **range** (a volume from -40 to 0 is easier to use than -60 to +20). **Remove** takes it off the page.
6. Press **Done**.

Once a design is deployed, pages are saved as you edit and kept with the running design (and in its backups and
exports): they need no deploy. Before the first deploy they are saved in the draft and go live with it.

**＋ Signals page** makes a page with a meter for every signal in the deployed design: a quick way to see the whole
house's levels at once. **Delete page** (in Edit page) removes a page.

### What can go on a page

| Control | Widget | Examples |
|---|---|---|
| A number | fader or text | *Gain (dB)*, *Ducking depth (dB)*, a delay, an EQ band |
| A switch | toggle | *Mute*, a Test Tone's *On*, *Loop until stopped* |
| A choice | select | the Router's *Selected input*, the voice assistant's *Wake word model* |
| A trigger | button | a Sound player's *Play* and *Stop*, the assistant's *Push to talk*, a preset's *Recall* |
| A meter | meter | any block's output level, a Meter block, the clean mic |
| The voice assistant | toggle, text | *Wake word*, *Talk (hold)*, *Heard*, *Reply*, *Voice state*, *Assist link* |

A control only exists if its block is deployed: a panel item whose block was removed is listed by
[Check](05-canvas.md#check).

## Presets

A preset stores the values of a set of controls and recalls them with a fade: *Evening* turns every room down over
3 seconds, *Party* brings them up.

- **Save**: in **Edit page**, press **＋ Save preset…**, give it a name and a fade time, and choose **which controls**:
  the controls on this page, or every live control of the design. It stores their current values.
- **Update**: in Edit page, press an existing preset: it is saved again from the current values.
- **Delete**: the **✕** on a preset in Edit page.
- **Recall**: press it on the page, or from Home Assistant (a *Preset* select and a *Recall …* button per preset).

A preset skips controls that no longer exist and says which.

Next: [The Network tab →](09-network.md)
