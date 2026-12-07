// Owl Designer: the designer page (React 18 + React Flow 11, vendored; no build step). designer.html loads the libraries
// and the canvas helpers as plain scripts, then this module; the page's code is native ES modules in designer/, which
// the browser loads as they are:
//   lib.js        what the modules take from the plain scripts (React, React Flow, wires.js, devices.js, cards.js)
//   api.js        the JSON API, the page's settings, live values over the WebSocket
//   model.js      helpers on the design: what a draft changes, names and ids, ports, colours, how a control is shown
//   check.js      Check design and the machine status strip
//   probe.js      listening to a point of the graph, playing a test signal into an input
//   canvas.js     blocks, boxes, notes, machine cards and the routed wires
//   inspector.js  the right panel
//   devices.js    the Devices list (left panel) and adding a machine
//   menus.js      the toolbar's menus, the deploy plan, the page shown when the engine does not answer
//   panels.js     the Panels tab
//   app.js        the page itself: its state, the toolbar, the canvas and the panels beside it
import { h, ReactDOM, ReactFlowProvider } from "./designer/lib.js";
import { App } from "./designer/app.js";

ReactDOM.createRoot(document.getElementById("app")).render(h(ReactFlowProvider, null, h(App)));
