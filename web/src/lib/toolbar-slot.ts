import { createContext } from "react";

/** The window toolbar element that pages render their title and actions into. */
export const ToolbarSlotContext = createContext<HTMLElement | null>(null);
