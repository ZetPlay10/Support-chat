import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api, errorMessage } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { ConversationList } from '../components/ConversationList'
import { oldestFirst, upsertConversation } from '../conversations'
import { useRealtime, useSubscription } from '../realtime/RealtimeContext'

// Conversatiile care asteapta un agent (GET /api/conversations/queue: doar AGENT si ADMIN)
export function QueuePage() {
  const { user } = useAuth()
  const [queue, setQueue] = useState(null)
  const [error, setError] = useState(null)
  const { connected } = useRealtime()
  const navigate = useNavigate()

  // Reincarcam si la (re)conectare: evenimentele pierdute cat timp conexiunea a fost cazuta
  useEffect(() => {
    api
      .get('/conversations/queue')
      .then((res) => {
        setQueue(res.data)
        setError(null)
      })
      .catch((err) => setError(errorMessage(err)))
  }, [connected])

  // Conversatie noua -> intra in coada; preluata sau inchisa -> iese din coada
  // (pentru cele iesite serverul trimite doar {id, status}, fara detalii)
  useSubscription('/topic/queue', (event) => {
    if (event.type !== 'CONVERSATION_CHANGED') return
    const c = event.payload
    setQueue((list) => {
      if (!list) return list
      return c.status === 'WAITING'
        ? upsertConversation(list, c).sort(oldestFirst)
        : list.filter((x) => x.id !== c.id)
    })
  })

  async function assign(id) {
    setError(null)
    try {
      await api.post(`/conversations/${id}/assign`)
      navigate(`/conversatii/${id}`)
    } catch (err) {
      // 409: alt agent a preluat-o intre timp; evenimentul o scoate oricum din lista
      setError(errorMessage(err))
      setQueue((list) => list.filter((c) => c.id !== id))
    }
  }

  return (
    <section className="card">
      <h1>Coada de asteptare</h1>
      {error && <p className="alert" role="alert">{error}</p>}
      {queue === null && !error && <p className="muted">Se incarca...</p>}
      {queue && (
        <ConversationList
          conversations={queue}
          empty="Nicio conversatie nu asteapta."
          // doar agentii preiau conversatii (adminul doar vede coada)
          action={user.role === 'AGENT' ? (c) => <button type="button" onClick={() => assign(c.id)}>Preia</button> : undefined}
        />
      )}
    </section>
  )
}
