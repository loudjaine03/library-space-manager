import { useEffect, useState } from "react";
import { Client, Zone } from "../api";

interface Props {
  client: Client;
  fail: (e: unknown) => void;
}

/** Live occupancy of the free-access spaces, measured by people-counting sensors. */
export default function OccupancyPage({ client, fail }: Props) {
  const [zones, setZones] = useState<Zone[]>([]);
  const [pulse, setPulse] = useState<string | null>(null);

  useEffect(() => { client.occupancy().then(setZones).catch(fail); }, [client, fail]);
  useEffect(() => client.onOccupancy((e) => {
    setZones((zs) => zs.map((z) => (z.zoneId === e.zoneId ? { ...z, count: e.count, updatedAt: Date.now() } : z)));
    setPulse(e.zoneId);
    window.setTimeout(() => setPulse((p) => (p === e.zoneId ? null : p)), 700);
  }), [client]);

  return (
    <div className="page">
      <h1>Affluence en direct</h1>
      <p className="muted">
        La salle de lecture et la bibliothèque sont en <b>accès libre</b> : elles ne se réservent pas. Des capteurs de comptage
        placés aux entrées mesurent en continu le nombre de personnes présentes, pour vous aider à choisir le bon moment.
      </p>
      <div className="zones">
        {zones.map((z) => {
          const pct = z.capacity ? Math.round((z.count / z.capacity) * 100) : 0;
          const level = pct >= 90 ? "full" : pct >= 60 ? "busy" : "calm";
          const label = level === "full" ? "Presque complet" : level === "busy" ? "Fréquenté" : "Calme";
          const free = Math.max(0, z.capacity - z.count);
          return (
            <div key={z.zoneId} className={"zone card " + level + (pulse === z.zoneId ? " pulse" : "")}>
              <div className="zone-head">
                <span className="zone-icon">{z.zoneId === "bibliotheque" ? "📚" : "📖"}</span>
                <div>
                  <h3>{z.name}</h3>
                  <span className={"badge-level " + level}>{label}</span>
                </div>
              </div>
              <div className="zone-count"><b>{z.count}</b> / {z.capacity} personnes</div>
              <div className="gauge"><span style={{ width: `${Math.min(100, pct)}%` }} /></div>
              <div className="zone-foot">
                <span>{free} place{free > 1 ? "s" : ""} libre{free > 1 ? "s" : ""} · {pct} %</span>
                <span className="muted small">
                  {z.updatedAt ? `capteur ${z.sensorId} · ${new Date(z.updatedAt).toLocaleTimeString("fr-FR")}` : "en attente du capteur…"}
                </span>
              </div>
            </div>
          );
        })}
      </div>
      <div className="card explain">
        <b>Comment ça marche ?</b> Chaque capteur compte les entrées et les sorties et les envoie au serveur toutes les
        quelques secondes par un appel CORBA <code>reportOccupancy()</code>, signé avec une clé secrète (HMAC-SHA256).
        Le serveur met à jour le nombre de personnes dans MongoDB et prévient immédiatement tous les clients
        (rappel <code>onOccupancyChanged</code>). Dans ce projet, les capteurs sont simulés par un programme.
      </div>
    </div>
  );
}
