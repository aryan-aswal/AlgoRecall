import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App'
import { isDesktop } from './lib/desktop'
import { initAppearance } from './lib/use-theme'

if (isDesktop) document.documentElement.classList.add('desktop')
initAppearance()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
