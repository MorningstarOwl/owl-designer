// Owl Designer: what the modules take from the plain scripts designer.html loads before them: React 18 and React Flow 11
// (the vendored UMD builds) and the canvas helpers wires.js, devices.js and cards.js (UMD too, so that node can test them).
export const React = window.React, ReactDOM = window.ReactDOM;
export const { useState, useEffect, useLayoutEffect, useMemo, useCallback, useRef } = React;
export const h = React.createElement;
export const RF = window.ReactFlow;
export const Flow = RF.default || RF.ReactFlow;
export const { Handle, Position, Background, Controls, ReactFlowProvider, useReactFlow, MarkerType } = RF;
export const OwlWires = window.OwlWires, OwlDevices = window.OwlDevices, OwlCards = window.OwlCards;
