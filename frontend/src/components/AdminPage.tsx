import { FormEvent, useCallback, useEffect, useState } from "react";
import { Booking, CATEGORIES, Client, MODES, Room, ROOM_TYPES, ServerInfo, StressResult, frenchDate, isoDate, whoMayBook } from "../api";
import { BookingTable } from "./MyBookingsPage";

interface Props {
  client: Client;
  info: ServerInfo;
  notify: (t: string, k?: "ok" | "err" | "info") => void;
  fail: (e: unknown) => void;
}

type Sub = "bookings" | "rooms" | "stats" | "audit" | "stress";

export default function AdminPage(p: Props) {
  const [sub, setSub] = useState<Sub>("bookings");
  return (
    <div className="page">
      <h1>Administration</h1>
      <div className="subtabs">
        <button className={sub === "bookings" ? "active" : ""} onClick={() => setSub("bookings")}>Réservations du jour</button>
        <button className={sub === "rooms" ? "active" : ""} onClick={() => setSub("rooms")}>Salles</button>
        <button className={sub === "stats" ? "active" : ""} onClick={() => setSub("stats")}>Statistiques</button>
        <button className={sub === "audit" ? "active" : ""} onClick={() => setSub("audit")}>Journal d'audit</button>
        <button className={sub === "stress" ? "active" : ""} onClick={() => setSub("stress")}>Test de concurrence</button>
      </div>
      {sub === "bookings" && <DayBookings {...p} />}
      {sub === "rooms" && <RoomsAdmin {...p} />}
      {sub === "stats" && <Stats {...p} />}
      {sub === "audit" && <Audit {...p} />}
      {sub === "stress" && <Stress {...p} />}
    </div>
  );
}

function tomorrow() {
  const d = new Date();
  return isoDate(new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1));
}

function DayBookings({ client, notify, fail }: Props) {
  const [date, setDate] = useState(tomorrow());
  const [list, setList] = useState<Booking[]>([]);
  const load = useCallback(() => { client.allBookings(date).then(setList).catch(fail); }, [client, date, fail]);
  useEffect(load, [load]);
  useEffect(() => client.onSlotChanged(() => load()), [client, load]);
  const cancel = async (b: Booking) => {
    if (!window.confirm(`Annuler la réservation de ${b.fullName} (${b.roomName}, ${b.slotLabel}) ?`)) return;
    try { await client.cancel(b.bookingId); notify("Réservation annulée", "ok"); load(); } catch (e) { fail(e); }
  };
  return (
    <>
      <div className="toolbar">
        <label className="inline">Date <input type="date" value={date} onChange={(e) => setDate(e.target.value)} /></label>
        <span className="muted">{list.filter((b) => b.status !== "CANCELLED").length} réservation(s) active(s) le {frenchDate(date, true)}</span>
      </div>
      <BookingTable rows={list} onCancel={cancel} showUser empty="Aucune réservation pour cette date." />
    </>
  );
}

const EMPTY_ROOM: Room = {
  roomId: "", name: "", type: "MEETING", bookingMode: "WHOLE", allowedCategories: ["STUDENT", "TEACHER", "STAFF"],
  capacity: 10, equipment: "", description: "", open: true,
};

function RoomsAdmin({ client, notify, fail }: Props) {
  const [rooms, setRooms] = useState<Room[]>([]);
  const [form, setForm] = useState<Room>(EMPTY_ROOM);
  const load = useCallback(() => { client.rooms().then(setRooms).catch(fail); }, [client, fail]);
  useEffect(load, [load]);

  const toggle = async (r: Room) => {
    try {
      await client.saveRoom({ ...r, open: !r.open });
      notify(r.open ? `${r.name} est maintenant fermée` : `${r.name} est de nouveau ouverte`, "ok");
      load();
    } catch (e) { fail(e); }
  };
  const save = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await client.saveRoom(form);
      notify("Salle enregistrée", "ok");
      setForm(EMPTY_ROOM);
      load();
    } catch (err) { fail(err); }
  };
  return (
    <div className="two-col">
      <table className="table">
        <thead><tr><th>Espace</th><th>Mode</th><th>Places</th><th>Réservable par</th><th>État</th><th /></tr></thead>
        <tbody>
          {rooms.map((r) => (
            <tr key={r.roomId}>
              <td><b>{r.name}</b><div className="muted small">{r.equipment}</div></td>
              <td>{MODES[r.bookingMode]}</td>
              <td>{r.capacity}</td>
              <td>{r.bookingMode === "FREE" ? "—" : whoMayBook(r.allowedCategories)}</td>
              <td><span className={"status " + (r.open ? "CONFIRMED" : "CANCELLED")}>{r.open ? "Ouverte" : "Fermée"}</span></td>
              <td className="nowrap">
                <button className="small ghost dark" onClick={() => setForm(r)}>Modifier</button>{" "}
                <button className="small" onClick={() => toggle(r)}>{r.open ? "Fermer" : "Ouvrir"}</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <form className="card form" onSubmit={save}>
        <h3>{rooms.some((r) => r.roomId === form.roomId) ? "Modifier la salle" : "Ajouter une salle"}</h3>
        <label>Identifiant<input value={form.roomId} onChange={(e) => setForm({ ...form, roomId: e.target.value.toLowerCase() })}
          placeholder="ex. lecture" required pattern="[a-z0-9-]{2,40}" /></label>
        <label>Nom<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} required /></label>
        <div className="row2">
          <label>Type
            <select value={form.type} onChange={(e) => setForm({ ...form, type: e.target.value })}>
              {Object.entries(ROOM_TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
            </select>
          </label>
          <label>Capacité<input type="number" min={1} max={500} value={form.capacity}
            onChange={(e) => setForm({ ...form, capacity: Number(e.target.value) })} /></label>
        </div>
        <label>Mode de réservation
          <select value={form.bookingMode} onChange={(e) => setForm({ ...form, bookingMode: e.target.value as Room["bookingMode"] })}>
            {Object.entries(MODES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </label>
        {form.bookingMode !== "FREE" && (
          <div className="checks">
            <span>Privilèges : qui peut réserver ?</span>
            {Object.entries(CATEGORIES).map(([k, v]) => (
              <label key={k} className="check">
                <input type="checkbox" checked={form.allowedCategories.includes(k)} onChange={(e) => setForm({
                  ...form,
                  allowedCategories: e.target.checked ? [...form.allowedCategories, k] : form.allowedCategories.filter((c) => c !== k),
                })} /> {v}
              </label>
            ))}
          </div>
        )}
        <label>Équipement<input value={form.equipment} onChange={(e) => setForm({ ...form, equipment: e.target.value })} /></label>
        <label>Description<textarea rows={2} value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} /></label>
        <div className="row-end">
          <button type="button" className="ghost dark" onClick={() => setForm(EMPTY_ROOM)}>Vider</button>
          <button type="submit">Enregistrer</button>
        </div>
      </form>
    </div>
  );
}

function Stats({ client, fail }: Props) {
  const [stats, setStats] = useState<{ roomName: string; confirmed: number; cancelled: number }[]>([]);
  useEffect(() => { client.stats().then(setStats).catch(fail); }, [client, fail]);
  const max = Math.max(1, ...stats.map((s) => s.confirmed + s.cancelled));
  const total = stats.reduce((a, s) => a + s.confirmed, 0);
  const cancelled = stats.reduce((a, s) => a + s.cancelled, 0);
  return (
    <>
      <div className="kpis">
        <div className="kpi"><span>Réservations</span><b>{total}</b></div>
        <div className="kpi"><span>Annulations</span><b>{cancelled}</b></div>
        <div className="kpi"><span>Salles</span><b>{stats.length}</b></div>
      </div>
      <div className="card bars">
        <h3>Réservations par salle</h3>
        {stats.map((s) => (
          <div className="bar-row" key={s.roomName}>
            <span className="bar-label">{s.roomName}</span>
            <span className="bar-track">
              <span className="bar ok" style={{ width: `${(s.confirmed / max) * 100}%` }} />
              <span className="bar ko" style={{ width: `${(s.cancelled / max) * 100}%` }} />
            </span>
            <span className="bar-val">{s.confirmed}{s.cancelled ? ` (+${s.cancelled} annulée${s.cancelled > 1 ? "s" : ""})` : ""}</span>
          </div>
        ))}
      </div>
    </>
  );
}

const ACTIONS: Record<string, string> = {
  LOGIN: "Connexion", LOGIN_FAILED: "Échec de connexion", ACCOUNT_LOCKED: "Compte bloqué", LOGOUT: "Déconnexion",
  REGISTER: "Inscription", BOOK: "Réservation", CANCEL: "Annulation", CANCEL_DENIED: "Annulation refusée",
  ADMIN_DENIED: "Accès admin refusé", ROOM_CREATED: "Salle créée", ROOM_UPDATED: "Salle modifiée",
  SERVER_START: "Démarrage du serveur", SERVER_STOP: "Arrêt du serveur", ADMIN_CREATED: "Compte admin créé",
  REPLAY_BLOCKED: "Rejeu bloqué", PRIVILEGE_DENIED: "Privilège insuffisant",
};

function Audit({ client, fail }: Props) {
  const [entries, setEntries] = useState<{ time: number; username: string; action: string; details: string }[]>([]);
  const load = useCallback(() => { client.audit(100).then(setEntries).catch(fail); }, [client, fail]);
  useEffect(load, [load]);
  return (
    <>
      <div className="toolbar"><button className="small" onClick={load}>Actualiser</button>
        <span className="muted">100 derniers événements (aucune donnée personnelle ni mot de passe n'y figure)</span></div>
      <table className="table">
        <thead><tr><th>Date et heure</th><th>Utilisateur</th><th>Action</th><th>Détails</th></tr></thead>
        <tbody>
          {entries.map((e, i) => (
            <tr key={i} className={/FAILED|LOCKED|DENIED|REPLAY/.test(e.action) ? "row-warn" : ""}>
              <td className="nowrap">{new Date(e.time).toLocaleString("fr-FR")}</td>
              <td>{e.username}</td>
              <td>{ACTIONS[e.action] ?? e.action}</td>
              <td>{e.details}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}

function Stress({ client, info, notify, fail }: Props) {
  const [rooms, setRooms] = useState<Room[]>([]);
  const [roomId, setRoomId] = useState("postes");
  const [seat, setSeat] = useState(1);
  const [date, setDate] = useState(tomorrow());
  const [slot, setSlot] = useState(info.slotCount - 1);
  const [threads, setThreads] = useState(50);
  const [result, setResult] = useState<StressResult | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { client.rooms().then(setRooms).catch(fail); }, [client, fail]);
  const run = async () => {
    setBusy(true);
    setResult(null);
    try {
      const room = rooms.find((x) => x.roomId === roomId);
      const r = await client.stressTest(roomId, date, slot, room?.bookingMode === "SEAT" ? seat : 0, threads);
      setResult(r);
      notify(`${r.threads} requêtes simultanées : ${r.success} réussie, ${r.slotTaken} refusées`, "ok");
    } catch (e) { fail(e); } finally { setBusy(false); }
  };
  const label = (i: number) => `${String(info.openingHour + i).padStart(2, "0")}:00 - ${String(info.openingHour + i + 1).padStart(2, "0")}:00`;
  return (
    <>
      <div className="card explain">
        <b>Démonstration du multithreading.</b> L'application cliente lance {threads} threads qui envoient <i>en même temps</i>
        {" "}une requête CORBA <code>bookRoom()</code> pour le <b>même</b> créneau (et le même poste). Grâce au verrou par salle
        et par jour (et à l'index unique de MongoDB), le serveur doit accepter <b>exactement une</b> réservation et refuser
        toutes les autres avec l'exception <code>SlotTaken</code>.
      </div>
      <div className="toolbar wrap">
        <label className="inline">Salle
          <select value={roomId} onChange={(e) => setRoomId(e.target.value)}>
            {rooms.filter((r) => r.bookingMode !== "FREE").map((r) => <option key={r.roomId} value={r.roomId}>{r.name}</option>)}
          </select>
        </label>
        {rooms.find((r) => r.roomId === roomId)?.bookingMode === "SEAT" && (
          <label className="inline">Poste <input type="number" min={1} max={rooms.find((r) => r.roomId === roomId)?.capacity ?? 16}
            value={seat} onChange={(e) => setSeat(Number(e.target.value))} style={{ width: 70 }} /></label>
        )}
        <label className="inline">Date <input type="date" value={date} onChange={(e) => setDate(e.target.value)} /></label>
        <label className="inline">Créneau
          <select value={slot} onChange={(e) => setSlot(Number(e.target.value))}>
            {Array.from({ length: info.slotCount }, (_, i) => <option key={i} value={i}>{label(i)}</option>)}
          </select>
        </label>
        <label className="inline">Threads <input type="number" min={2} max={200} value={threads}
          onChange={(e) => setThreads(Number(e.target.value))} style={{ width: 80 }} /></label>
        <button onClick={run} disabled={busy}>{busy ? "Test en cours…" : "Lancer le test"}</button>
      </div>
      {result && (
        <>
          <div className="kpis">
            <div className="kpi good"><span>Réussie(s)</span><b>{result.success}</b></div>
            <div className="kpi"><span>Refusées (SlotTaken)</span><b>{result.slotTaken}</b></div>
            <div className="kpi"><span>Erreurs</span><b>{result.errors}</b></div>
            <div className="kpi"><span>Durée totale</span><b>{result.totalMs} ms</b></div>
          </div>
          <table className="table">
            <thead><tr><th>Requête</th><th>Thread</th><th>Résultat</th><th>Message du serveur</th><th>Temps</th></tr></thead>
            <tbody>
              {[...result.results].sort((a, b) => (a.outcome === "SUCCESS" ? -1 : b.outcome === "SUCCESS" ? 1 : a.request - b.request))
                .slice(0, 12).map((r) => (
                  <tr key={r.request} className={r.outcome === "SUCCESS" ? "row-good" : ""}>
                    <td>#{r.request}</td><td><code>{r.thread}</code></td>
                    <td>{r.outcome === "SUCCESS" ? "✅ Réservée" : r.outcome === "SLOT_TAKEN" ? "⛔ SlotTaken" : "❌ Erreur"}</td>
                    <td>{r.detail}</td><td>{r.ms} ms</td>
                  </tr>
                ))}
            </tbody>
          </table>
          <p className="muted small">Affichage des 12 premières lignes sur {result.results.length}.</p>
        </>
      )}
    </>
  );
}
