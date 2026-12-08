import { Client } from '@stomp/stompjs'
import { useEffect, useMemo, useState } from 'react'
import { useAuth } from '../auth/AuthContext'
import { loadToken } from '../auth/tokenStore'
import { RealtimeContext } from './RealtimeContext'

// ws://host/ws (wss:// pe https); in dezvoltare Vite trimite /ws catre Spring Boot (proxy)
function brokerUrl() {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  return `${protocol}://${window.location.host}/ws`
}

// O singura conexiune STOMP cat timp utilizatorul e logat; se inchide la delogare
// (inclusiv la expirarea token-ului, cand AuthProvider face logout).
export function RealtimeProvider({ children }) {
  const userId = useAuth().user?.id
  const [client, setClient] = useState(null)
  const [connected, setConnected] = useState(false)

  useEffect(() => {
    if (!userId) return
    let active = true // callback-urile unei conexiuni deja inchise (ex.: dupa delogare) sunt ignorate
    const stomp = new Client({
      brokerURL: brokerUrl(),
      reconnectDelay: 3000, // reincercam la 3 secunde dupa o deconectare
      // inainte de fiecare (re)conectare punem token-ul curent in frame-ul CONNECT
      beforeConnect: (c) => {
        const token = loadToken()
        if (!token) {
          c.deactivate() // token expirat intre timp: AuthProvider va face logout
          return
        }
        c.connectHeaders = { Authorization: `Bearer ${token.accessToken}` }
      },
      onConnect: () => {
        if (!active) return
        setClient(stomp)
        setConnected(true)
      },
      onWebSocketClose: () => {
        if (active) setConnected(false)
      },
      onStompError: (frame) => console.warn('STOMP:', frame.headers.message),
    })
    stomp.activate()
    return () => {
      active = false
      stomp.deactivate()
      setClient(null)
      setConnected(false)
    }
  }, [userId])

  const value = useMemo(() => ({ client, connected }), [client, connected])
  return <RealtimeContext.Provider value={value}>{children}</RealtimeContext.Provider>
}
