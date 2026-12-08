import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, errorMessage } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { formatTime, mergeMessages } from '../conversations'
import { useRealtime, useSubscription } from '../realtime/RealtimeContext'

const STATUS_LABEL = { WAITING: 'In asteptare', ACTIVE: 'Activa', CLOSED: 'Inchisa' }

// key={id}: la trecerea la alta conversatie pornim cu stare noua (mesaje, erori, text)
export function ConversationRoute() {
  const { id } = useParams()
  return <ConversationPage key={id} id={id} />
}

function ConversationPage({ id }) {
  const { user } = useAuth()
  const { client, connected } = useRealtime()
  const [conversation, setConversation] = useState(null)
  const [messages, setMessages] = useState([])
  const [allowed, setAllowed] = useState(false) // true dupa ce REST a confirmat accesul
  const [loadError, setLoadError] = useState(null)
  const [error, setError] = useState(null)
  const [text, setText] = useState('')
  const endRef = useRef(null)
  const pendingRef = useRef(null) // ultimul text trimis, pana confirma serverul (ecou sau eroare)

  // Istoricul vine prin REST. Il reincarcam si la (re)conectare, ca sa prindem mesajele
  // trimise cat timp conexiunea a fost cazuta; mergeMessages elimina dublurile.
  useEffect(() => {
    let cancelled = false
    Promise.all([api.get(`/conversations/${id}`), api.get(`/conversations/${id}/messages`)])
      .then(([c, m]) => {
        if (cancelled) return
        setConversation(c.data)
        setMessages((current) => mergeMessages(current, m.data))
        setAllowed(true)
        setLoadError(null) // ex.: eroarea de retea de cat timp serverul a fost oprit
      })
      .catch((err) => {
        if (cancelled) return
        setLoadError(errorMessage(err))
        setAllowed(false)
      })
    return () => {
      cancelled = true
    }
  }, [id, connected])

  // Abonarea abia dupa ce REST a confirmat accesul (serverul verifica oricum si el la SUBSCRIBE)
  useSubscription(allowed ? `/topic/conversations/${id}` : null, (event) => {
    if (event.type === 'MESSAGE_SENT') {
      if (event.payload.senderId === user.id) pendingRef.current = null
      setMessages((current) => mergeMessages(current, [event.payload]))
    } else if (event.type === 'MESSAGES_READ') {
      // doar pana la mesajul marcat de server; cele venite intre timp raman necitite
      const { readerId, upToMessageId } = event.payload
      setMessages((current) =>
        current.map((m) => (m.senderId !== readerId && !m.read && m.id <= upToMessageId ? { ...m, read: true } : m)),
      )
    } else if (event.type === 'CONVERSATION_CHANGED') {
      const changed = event.payload
      // alt agent a preluat conversatia pe care o priveam din coada: nu mai avem acces la ea
      if (user.role === 'AGENT' && changed.agent && changed.agent.id !== user.id) {
        setAllowed(false)
        setLoadError('Conversatia a fost preluata de alt agent.')
        return
      }
      setConversation(changed)
    }
  })

  // Erorile trimiterii pe WebSocket (403, 404, 409, 400) vin doar catre noi.
  // Punem textul inapoi in casuta, ca utilizatorul sa nu piarda ce a scris.
  useSubscription('/user/queue/errors', (problem) => {
    setError(problem.detail ?? problem.title)
    const pending = pendingRef.current
    pendingRef.current = null
    if (pending) setText((current) => current || pending)
  })

  const isParticipant =
    conversation !== null && (conversation.client.id === user.id || conversation.agent?.id === user.id)
  const canWrite = isParticipant && conversation.status !== 'CLOSED'

  // Cat timp pagina e deschisa, mesajele primite sunt marcate ca citite (adminul doar priveste).
  // Depinde de ultimul mesaj necitit: unul nou, venit cat timp cererea precedenta era pe drum,
  // declanseaza o cerere noua.
  const lastUnreadId = messages.reduce((max, m) => (m.senderId !== user.id && !m.read ? Math.max(max, m.id) : max), 0)
  useEffect(() => {
    if (!isParticipant || !lastUnreadId) return
    api.post(`/conversations/${id}/read`).catch(() => {})
  }, [id, isParticipant, lastUnreadId])

  // Derulam la ultimul mesaj cand apare unul nou
  useEffect(() => {
    endRef.current?.scrollIntoView({ block: 'end' })
  }, [messages.length])

  const send = useCallback(() => {
    const content = text.trim()
    if (!content) return
    if (!client || !connected) {
      setError('Nu exista conexiune cu serverul. Mesajul nu a fost trimis.')
      return
    }
    client.publish({
      destination: `/app/conversations/${id}/send`,
      body: JSON.stringify({ content }),
      headers: { 'content-type': 'application/json' },
    })
    pendingRef.current = content
    setText('')
    setError(null)
  }, [client, connected, id, text])

  function handleKeyDown(e) {
    // Enter trimite, Shift+Enter face rand nou (isComposing: tastaturi cu diacritice compuse)
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
      e.preventDefault()
      send()
    }
  }

  async function runAction(action) {
    setError(null)
    try {
      const { data } = await api.post(`/conversations/${id}/${action}`)
      setConversation(data)
    } catch (err) {
      setError(errorMessage(err))
    }
  }

  if (loadError) {
    return (
      <section className="card">
        <p className="alert" role="alert">{loadError}</p>
        <Link to="/">Inapoi</Link>
      </section>
    )
  }
  if (!conversation) return <p className="muted">Se incarca...</p>

  return (
    <section className="card chat">
      <header className="chat-header">
        <div>
          <h1>{conversation.subject}</h1>
          <div className="muted small">
            #{conversation.id} · {conversation.client.displayName}
            {conversation.agent && <> · agent: {conversation.agent.displayName}</>}
            {' · '}
            <span className={`status status-${conversation.status.toLowerCase()}`}>
              {STATUS_LABEL[conversation.status]}
            </span>
          </div>
        </div>
        <div className="row-end">
          {user.role === 'AGENT' && conversation.status === 'WAITING' && (
            <button type="button" onClick={() => runAction('assign')}>Preia</button>
          )}
          {conversation.status !== 'CLOSED' && (isParticipant || user.role === 'ADMIN') && (
            <button type="button" className="secondary" onClick={() => runAction('close')}>Inchide</button>
          )}
        </div>
      </header>

      {error && <p className="alert" role="alert">{error}</p>}

      <ol className="messages" aria-live="polite">
        {messages.length === 0 && <li className="muted">Niciun mesaj inca.</li>}
        {messages.map((m) => {
          const mine = m.senderId === user.id
          return (
            <li key={m.id} className={`message ${mine ? 'mine' : ''}`}>
              {!mine && <div className="small muted">{m.senderName}</div>}
              <div className="bubble">{m.content}</div>
              <div className="small muted">
                {formatTime(m.sentAt)}
                {mine && <> · {m.read ? 'citit' : 'trimis'}</>}
              </div>
            </li>
          )
        })}
        <li ref={endRef} aria-hidden="true" />
      </ol>

      {canWrite ? (
        <form className="composer" onSubmit={(e) => { e.preventDefault(); send() }}>
          <label htmlFor="message" className="sr-only">Mesaj</label>
          <textarea id="message" rows={2} maxLength={5000} placeholder="Scrieti un mesaj (Shift+Enter pentru rand nou)"
            value={text} onChange={(e) => setText(e.target.value)} onKeyDown={handleKeyDown} />
          <button type="submit" disabled={!connected || !text.trim()}>Trimite</button>
        </form>
      ) : (
        <p className="muted small">
          {conversation.status === 'CLOSED'
            ? 'Conversatia este inchisa.'
            : user.role === 'ADMIN'
              ? 'Adminul poate citi conversatia, dar nu scrie in ea.'
              : 'Preluati conversatia ca sa puteti raspunde.'}
        </p>
      )}
    </section>
  )
}
