export function App() {
  return (
    <main className="min-h-screen bg-slate-950 text-slate-100 flex items-center justify-center p-6">
      <div className="max-w-xl w-full rounded-2xl border border-slate-800 bg-slate-900/70 p-8 shadow-xl">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold uppercase tracking-widest text-emerald-400">
            FlashLedger
          </span>
          <span className="rounded-full bg-emerald-500/10 px-3 py-1 text-xs font-medium text-emerald-300 border border-emerald-500/20">
            Double-Entry Core Ready
          </span>
        </div>
        <h1 className="mt-4 text-3xl font-bold tracking-tight text-white">
          Flash-Sale Inventory &amp; Ledger Engine
        </h1>
        <p className="mt-3 text-sm leading-relaxed text-slate-400">
          PostgreSQL 16 minor-unit ledger schema, pessimistic lock ordering, and transactional
          outbox foundation initialized.
        </p>
      </div>
    </main>
  );
}

export default App;
