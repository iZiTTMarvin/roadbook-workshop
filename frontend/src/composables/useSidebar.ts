import { ref } from 'vue'

const STORAGE_KEY = 'luoshu.sidebar.collapsed'

const initialCollapsed = (() => {
  try {
    const saved = localStorage.getItem(STORAGE_KEY)
    if (saved === '1') return true
    if (saved === '0') return false
  } catch {
    /* ignore */
  }
  return window.innerWidth < 960
})()

const collapsed = ref(initialCollapsed)

export function useSidebar() {
  function setCollapsed(v: boolean) {
    collapsed.value = v
    try {
      localStorage.setItem(STORAGE_KEY, v ? '1' : '0')
    } catch {
      /* ignore */
    }
  }
  function toggleCollapsed() {
    setCollapsed(!collapsed.value)
  }
  return { collapsed, setCollapsed, toggleCollapsed }
}
