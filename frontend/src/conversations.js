// Ajutoare pentru listele actualizate live: un eveniment poate aduce o conversatie noua
// sau una pe care o avem deja (ex.: cea creata chiar de noi prin REST) -> o inlocuim, fara dubluri

export function upsertConversation(list, conversation) {
  const others = list.filter((c) => c.id !== conversation.id)
  return [...others, conversation]
}

export const newestFirst = (a, b) => new Date(b.createdAt) - new Date(a.createdAt)
export const oldestFirst = (a, b) => new Date(a.createdAt) - new Date(b.createdAt)

// Mesaje din REST si din WebSocket: unul singur pe id, in ordinea trimiterii.
// "read" trece doar din false in true, deci pastram true daca oricare sursa il are.
export function mergeMessages(current, incoming) {
  const byId = new Map(current.map((m) => [m.id, m]))
  for (const m of incoming) {
    const known = byId.get(m.id)
    byId.set(m.id, known ? { ...m, read: known.read || m.read } : m)
  }
  return [...byId.values()].sort((a, b) => a.id - b.id)
}

export const formatDate = (iso) =>
  new Date(iso).toLocaleString('ro-RO', { dateStyle: 'short', timeStyle: 'short' })

export const formatTime = (iso) =>
  new Date(iso).toLocaleTimeString('ro-RO', { hour: '2-digit', minute: '2-digit' })
