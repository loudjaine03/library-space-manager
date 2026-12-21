import { FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { Client, Room, ROOM_ICONS, ROOM_TYPES, Seat, ServerInfo, Slot, User, frenchDate, isoDate, whoMayBook } from "../api";

interface Props {
  client: Client;
  info: ServerInfo;
  user: User;
  notify: (t: string, k?: "ok" | "err" | "info") => void;
  fail: (e: unknown) => void;
}

export default function RoomsPage({ client, info, user, notify, fail }: Props) {
  const [rooms, setRooms] = useState<Room[]>([]);
  const [roomId, setRoomId] = useState<string | null>(null);
  const days = useMemo(() => {
    const out: string[] = [];
    const d = new Date();
    for (let i = 0; i <= info.maxDaysAhead; i++) out.push(isoDate(new Date(d.getFullYear(), d.getMonth(), d.getDate() + i)));
    return out;
  }, [info.maxDaysAhead]);
  const [date, setDate] = useState(days[1] ?? days[0]);
  const [slots, setSlots] = useState<Slot[]>([]);
  const [flash, setFlash] = useState<number | null>(null);
  const [booking, setBooking] = useState<Slot | null>(null);

  const bookable = rooms.filter((r) => r.bookingMode !== "FREE");
  const allowed = (r: Room) => user.role === "ADMIN" || r.allowedCategories.includes(user.category);

  useEffect(() => {
    client.rooms().then((r) => {
      setRooms(r);
      setRoomId((cur) => cur ?? r.find((x) => x.bookingMode !== "FREE")?.roomId ?? null);
    }).catch(fail);
  }, [client, fail]);

  const load = useCallback(() => {
    if (!roomId) return;
    client.availability(roomId, date).then(setSlots).catch(fail);
  }, [client, roomId, date, fail]);
  useEffect(load, [load]);

  // live updates pushed by the server (CORBA callback)
  useEffect(() => client.onSlotChanged((e) => {
    if (e.status === "ROOM_CHANGED") { client.rooms().then(setRooms).catch(() => {}); return; }
    if (e.roomId === roomId && e.date === date) {
      load();
      setFlash(e.slot);
      window.setTimeout(() => setFlash(null), 2500);
    }
  }), [client, roomId, date, load]);

  const room = rooms.find((r) => r.roomId === roomId);
  const canBook = room ? allowed(room) : false;
  const groups: [string, Room[]][] = [
    ["Salles à réserver", bookable.filter((r) => r.bookingMode === "WHOLE")],
    ["Postes informatiques", bookable.filter((r) => r.bookingMode === "SEAT")],
  ];

  return (
    <div className="rooms-layout">
      <aside className="room-list">
        {groups.map(([title, list]) => list.length > 0 && (
          <div key={title} className="group">
            <h2>{title}</h2>
            {list.map((r) => (
              <button key={r.roomId} className={"room-card" + (r.roomId === roomId ? " selected" : "") + (r.open ? "" : " closed")}
                onClick={() => setRoomId(r.roomId)}>
                <span className="room-icon">{ROOM_ICONS[r.type] ?? "🚪"}</span>
                <span className="room-text">
                  <span className="room-name">{r.name}</span>
                  <span className="room-meta">
                    {r.bookingMode === "SEAT" ? `${r.capacity} postes` : `${r.capacity} places`}
                    {r.open ? "" : " · fermée"}
                  </span>
                  {!allowed(r) && <span className="lock">🔒 {whoMayBook(r.allowedCategories)}</span>}
                </span>
              </button>
            ))}
          </div>
        ))}
        <div className="free-hint">
          📖 La <b>salle de lecture</b> et la <b>bibliothèque</b> sont en accès libre, sans réservation :
          consultez leur affluence dans l'onglet « Affluence en direct ».
        </div>
      </aside>

      <section className="room-detail">
        {room && (
          <>
            <div className="room-head">
              <div className="room-icon big">{ROOM_ICONS[room.type] ?? "🚪"}</div>
              <div>
                <h1>{room.name}</h1>
                <p className="muted">{room.description}</p>
                <div className="chips">
                  <span className="chip">{ROOM_TYPES[room.type]}</span>
                  <span className="chip">{room.bookingMode === "SEAT" ? `💻 ${room.capacity} postes` : `👤 ${room.capacity} places`}</span>
                  <span className="chip">🛠 {room.equipment}</span>
                  <span className="chip priv">🔑 Réservable par : {whoMayBook(room.allowedCategories)}</span>
                </div>
              </div>
            </div>

            {!room.open && <div className="banner warn">Cette salle est fermée temporairement par l'administration.</div>}
            {!canBook && <div className="banner info">Vous pouvez consulter les disponibilités, mais cette salle est réservée aux {whoMayBook(room.allowedCategories)}.</div>}
            {room.bookingMode === "SEAT" && canBook && <div className="banner tip">Choisissez un créneau, puis le poste que vous voulez réserver.</div>}

            <h3>Choisissez une date</h3>
            <div className="days">
              {days.map((d, i) => (
                <button key={d} className={"day" + (d === date ? " active" : "")} onClick={() => setDate(d)}>
                  <span className="day-name">{i === 0 ? "Aujourd'hui" : frenchDate(d).split(" ")[0]}</span>
                  <span className="day-num">{d.slice(8)}/{d.slice(5, 7)}</span>
                </button>
              ))}
            </div>

            <h3>Créneaux du {frenchDate(date, true)}</h3>
            <div className="legend">
              <span><i className="lg free" /> Libre</span>
              <span><i className="lg taken" /> {room.bookingMode === "SEAT" ? "Complet" : "Réservé"}</span>
              <span><i className="lg mine" /> Ma réservation</span>
              <span><i className="lg past" /> Passé</span>
              <span className="live">● mise à jour en direct</span>
            </div>
            <div className="slots">
              {slots.map((s) => {
                const state = s.past ? "past" : s.mine ? "mine" : s.free ? "free" : "taken";
                const clickable = state === "free" && room.open && canBook;
                const text = state === "past" ? "Passé" : s.mine ? "Ma réservation"
                  : room.bookingMode === "SEAT" ? (s.free ? `${s.freeSeats}/${s.totalSeats} postes libres` : "Complet")
                  : s.free ? "Libre" : "Réservé";
                return (
                  <button key={s.slot} className={"slot " + state + (flash === s.slot ? " flash" : "")}
                    disabled={!clickable} onClick={() => setBooking(s)}>
                    <span className="slot-time">{s.label}</span>
                    <span className="slot-state">{text}</span>
                  </button>
                );
              })}
            </div>
          </>
        )}
      </section>

      {booking && room && room.bookingMode === "WHOLE" && (
        <BookingDialog room={room} date={date} slot={booking} onClose={() => setBooking(null)}
          onConfirm={async (participants, purpose) => {
            try {
              await client.book(room.roomId, date, booking.slot, 0, participants, purpose);
              notify(`Réservation confirmée : ${room.name}, ${frenchDate(date)} ${booking.label}`, "ok");
            } catch (e) { fail(e); }
            setBooking(null);
            load();
          }} />
      )}
      {booking && room && room.bookingMode === "SEAT" && (
        <SeatDialog client={client} room={room} date={date} slot={booking} fail={fail} onClose={() => setBooking(null)}
          onConfirm={async (seat, purpose) => {
            try {
              const b = await client.book(room.roomId, date, booking.slot, seat, 1, purpose);
              notify(`Poste ${b.seat} réservé : ${frenchDate(date)} ${booking.label}`, "ok");
            } catch (e) { fail(e); }
            setBooking(null);
            load();
          }} />
      )}
    </div>
  );
}

function Recap({ room, date, slot }: { room: Room; date: string; slot: Slot }) {
  return (
    <div className="recap">
      <div><span>Date</span><b>{frenchDate(date, true)}</b></div>
      <div><span>Créneau</span><b>{slot.label}</b></div>
      <div><span>{room.bookingMode === "SEAT" ? "Postes libres" : "Capacité"}</span>
        <b>{room.bookingMode === "SEAT" ? `${slot.freeSeats} / ${slot.totalSeats}` : `${room.capacity} places`}</b></div>
    </div>
  );
}

function BookingDialog({ room, date, slot, onClose, onConfirm }: {
  room: Room; date: string; slot: Slot; onClose: () => void;
  onConfirm: (participants: number, purpose: string) => Promise<void>;
}) {
  const [participants, setParticipants] = useState(1);
  const [purpose, setPurpose] = useState("");
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => { e.preventDefault(); setBusy(true); await onConfirm(participants, purpose); setBusy(false); };
  return (
    <div className="modal-bg" onClick={onClose}>
      <form className="card modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <h3>Réserver {room.name}</h3>
        <Recap room={room} date={date} slot={slot} />
        <label>Nombre de participants
          <input type="number" min={1} max={room.capacity} value={participants}
            onChange={(e) => setParticipants(Number(e.target.value))} required />
        </label>
        <label>Motif de la réservation
          <textarea value={purpose} onChange={(e) => setPurpose(e.target.value.slice(0, 300))} rows={3}
            placeholder="Ex. : cours, soutenance, réunion de club…" required />
        </label>
        <p className="hint">🔒 Le motif est chiffré (AES-256-GCM) avant d'être enregistré dans la base de données.</p>
        <div className="row-end">
          <button type="button" className="ghost dark" onClick={onClose}>Annuler</button>
          <button type="submit" disabled={busy || !purpose.trim()}>{busy ? "Réservation…" : "Confirmer la réservation"}</button>
        </div>
      </form>
    </div>
  );
}

function SeatDialog({ client, room, date, slot, fail, onClose, onConfirm }: {
  client: Client; room: Room; date: string; slot: Slot; fail: (e: unknown) => void; onClose: () => void;
  onConfirm: (seat: number, purpose: string) => Promise<void>;
}) {
  const [seats, setSeats] = useState<Seat[]>([]);
  const [chosen, setChosen] = useState<number>(0);
  const [purpose, setPurpose] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => { client.seats(room.roomId, date, slot.slot).then(setSeats).catch(fail); }, [client, room.roomId, date, slot.slot, fail]);
  const submit = async (e: FormEvent) => { e.preventDefault(); setBusy(true); await onConfirm(chosen, purpose); setBusy(false); };
  return (
    <div className="modal-bg" onClick={onClose}>
      <form className="card modal wide" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <h3>Réserver un poste – {room.name}</h3>
        <Recap room={room} date={date} slot={slot} />
        <div className="seat-title">Choisissez votre poste <span className="muted small">(ou laissez « automatique »)</span></div>
        <div className="seats">
          <button type="button" className={"seat auto" + (chosen === 0 ? " chosen" : "")} onClick={() => setChosen(0)}>Automatique</button>
          {seats.map((s) => (
            <button type="button" key={s.seat} disabled={!s.free}
              className={"seat" + (s.free ? "" : s.mine ? " mine" : " taken") + (chosen === s.seat ? " chosen" : "")}
              onClick={() => setChosen(s.seat)}>
              💻<span>Poste {s.seat}</span>
            </button>
          ))}
        </div>
        <label>Motif <span className="muted small">(facultatif)</span>
          <input value={purpose} onChange={(e) => setPurpose(e.target.value.slice(0, 300))} placeholder="Ex. : recherche documentaire" />
        </label>
        <div className="row-end">
          <button type="button" className="ghost dark" onClick={onClose}>Annuler</button>
          <button type="submit" disabled={busy}>{busy ? "Réservation…" : chosen ? `Réserver le poste ${chosen}` : "Réserver un poste"}</button>
        </div>
      </form>
    </div>
  );
}
