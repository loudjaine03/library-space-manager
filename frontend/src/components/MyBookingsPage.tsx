import { useCallback, useEffect, useState } from "react";
import { Booking, Client, STATUS, frenchDate } from "../api";

interface Props {
  client: Client;
  notify: (t: string, k?: "ok" | "err" | "info") => void;
  fail: (e: unknown) => void;
}

export default function MyBookingsPage({ client, notify, fail }: Props) {
  const [list, setList] = useState<Booking[]>([]);
  const load = useCallback(() => { client.myBookings().then(setList).catch(fail); }, [client, fail]);
  useEffect(load, [load]);
  useEffect(() => client.onSlotChanged(() => load()), [client, load]);

  const cancel = async (b: Booking) => {
    if (!window.confirm(`Annuler la réservation de ${b.roomName} le ${frenchDate(b.date)} (${b.slotLabel}) ?`)) return;
    try {
      await client.cancel(b.bookingId);
      notify("Réservation annulée", "ok");
      load();
    } catch (e) {
      fail(e);
    }
  };

  const upcoming = list.filter((b) => b.status === "CONFIRMED");
  const others = list.filter((b) => b.status !== "CONFIRMED").reverse();

  return (
    <div className="page">
      <h1>Mes réservations</h1>
      <p className="muted">{upcoming.length} réservation(s) à venir</p>
      <BookingTable rows={upcoming} onCancel={cancel} empty="Aucune réservation à venir. Choisissez une salle dans l'onglet « Réserver »." />
      {others.length > 0 && (
        <>
          <h3>Historique</h3>
          <BookingTable rows={others} empty="" />
        </>
      )}
    </div>
  );
}

export function BookingTable({ rows, onCancel, empty, showUser }: {
  rows: Booking[]; onCancel?: (b: Booking) => void; empty: string; showUser?: boolean;
}) {
  if (rows.length === 0) return <div className="empty">{empty}</div>;
  return (
    <table className="table">
      <thead>
        <tr>
          {showUser && <th>Membre</th>}
          <th>Salle</th><th>Date</th><th>Créneau</th><th>Pers.</th><th>Motif</th><th>Statut</th>{onCancel && <th />}
        </tr>
      </thead>
      <tbody>
        {rows.map((b) => (
          <tr key={b.bookingId}>
            {showUser && <td><b>{b.fullName}</b><div className="muted small">{b.username}</div></td>}
            <td>{b.roomName}{b.seat > 0 && <div className="muted small">Poste {b.seat}</div>}</td>
            <td>{frenchDate(b.date)}</td>
            <td>{b.slotLabel}</td>
            <td>{b.participants}</td>
            <td className="purpose">{b.purpose}</td>
            <td><span className={"status " + b.status}>{STATUS[b.status]}</span></td>
            {onCancel && (
              <td>{b.status === "CONFIRMED" && <button className="small danger" onClick={() => onCancel(b)}>Annuler</button>}</td>
            )}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
