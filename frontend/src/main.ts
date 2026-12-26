import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import './style.css'
import { serverReady } from './api/wake'

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')

// Start waking a sleeping server while the visitor is still on the landing page.
serverReady()
