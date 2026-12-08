import { createContext, useContext, useEffect, useRef } from 'react'

export const RealtimeContext = createContext(null)

// { client, connected }: conexiunea STOMP comuna (RealtimeProvider)
export function useRealtime() {
  const ctx = useContext(RealtimeContext)
  if (!ctx) throw new Error('useRealtime trebuie folosit in interiorul <RealtimeProvider>')
  return ctx
}

// Abonare la o destinatie cat timp componenta e afisata; callback(event) primeste JSON-ul deja parsat.
// destination = null -> nicio abonare (ex.: pana cand REST confirma accesul).
// Dupa o reconectare, `connected` trece prin false -> true si abonarea se face din nou.
export function useSubscription(destination, callback) {
  const { client, connected } = useRealtime()
  const callbackRef = useRef(callback)

  // ultima versiune a callback-ului, fara sa refacem abonarea la fiecare randare
  useEffect(() => {
    callbackRef.current = callback
  })

  useEffect(() => {
    if (!client || !connected || !destination) return
    const subscription = client.subscribe(destination, (message) => {
      callbackRef.current(JSON.parse(message.body))
    })
    return () => {
      try {
        subscription.unsubscribe()
      } catch {
        // conexiunea s-a inchis deja: abonarea a disparut odata cu ea
      }
    }
  }, [client, connected, destination])
}
