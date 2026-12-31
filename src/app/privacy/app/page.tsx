import type { Metadata } from "next";

export const metadata: Metadata = { title: "Informativa privacy – CASA&TE Scanner" };

// Privacy notice of the Android app «CASA&TE Scanner» (mobile/): the address Google Play asks for, also opened from the
// app. DRAFT: the fields marked [da completare] are filled in and reviewed by the company before the app is public.
export default function AppPrivacyPage() {
  return (
    <main className="mx-auto w-full max-w-2xl px-4 py-8 leading-relaxed">
      <h1 className="text-2xl font-semibold">Informativa privacy – app CASA&amp;TE Scanner</h1>
      <p className="mt-1 text-sm text-slate-500">ai sensi dell&apos;art. 13 del Regolamento (UE) 2016/679 (GDPR)</p>

      <h2 className="mt-6 font-semibold">Titolare del trattamento</h2>
      <p>[da completare: ragione sociale, sede, e-mail di contatto privacy]</p>

      <h2 className="mt-6 font-semibold">A chi è rivolta l&apos;app</h2>
      <p>
        CASA&amp;TE Scanner è uno strumento di lavoro per il personale dei negozi e del magazzino. Funziona solo dopo aver
        collegato il dispositivo con un codice rilasciato dal nostro ufficio acquisti. Non è destinata ai minori.
      </p>

      <h2 className="mt-6 font-semibold">Dati trattati</h2>
      <ul className="list-disc pl-5">
        <li>Nome assegnato al dispositivo e negozio, versione dell&apos;app e di Android, data e ora dell&apos;ultimo collegamento.</li>
        <li>Dati di lavoro inseriti nell&apos;app: articoli letti, quantità, liste d&apos;ordine, trasferimenti, conteggi, note e
          messaggi all&apos;ufficio.</li>
        <li>Foto scattate dall&apos;utente (articoli e documenti di trasporto). Il testo dei documenti è letto sul dispositivo; la foto è
          inviata ai nostri sistemi solo quando l&apos;utente conferma.</li>
        <li>Nome di chi riceve la merce, se indicato alla consegna.</li>
      </ul>
      <p className="mt-2">
        L&apos;app non usa la posizione, la rubrica o il microfono, non contiene pubblicità e non vende dati. Il componente Google ML
        Kit, usato per leggere il testo sul dispositivo, può inviare a Google dati tecnici e di diagnostica sul proprio
        funzionamento, non le foto né il testo letto.
      </p>

      <h2 className="mt-6 font-semibold">Finalità e base giuridica</h2>
      <p>
        Gestire ordini, giacenze, trasferimenti e ricevimento della merce, e la sicurezza dei dispositivi collegati. Base
        giuridica: legittimo interesse all&apos;organizzazione del lavoro nei negozi e nel magazzino.
      </p>

      <h2 className="mt-6 font-semibold">Conservazione e sicurezza</h2>
      <p>
        I dati viaggiano su connessione cifrata (HTTPS). Sono conservati per [da completare: durata]. Scollegando il dispositivo
        l&apos;accesso ai nostri sistemi termina.
      </p>

      <h2 className="mt-6 font-semibold">Destinatari</h2>
      <p>Personale autorizzato e fornitori tecnici che operano per nostro conto: hosting presso Aruba (Italia).</p>

      <h2 className="mt-6 font-semibold">Diritti e cancellazione</h2>
      <p>
        È possibile chiedere accesso, rettifica, cancellazione o limitazione dei dati e opporsi al trattamento scrivendo a [da
        completare: indirizzo e-mail]. È inoltre possibile proporre reclamo al Garante per la protezione dei dati personali.
      </p>
    </main>
  );
}
