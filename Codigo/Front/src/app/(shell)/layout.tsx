"use client";

import { useState } from "react";
import AuthGuard from "@/components/auth/AuthGuard";
import Header from "@/components/layout/Header";
import Sidebar from "@/components/layout/Sidebar";

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  const [sidebarOpen, setSidebarOpen] = useState(false);

  return (
    <AuthGuard>
      <div className="flex flex-col h-screen">
        <Header onMenuClick={() => setSidebarOpen(true)} />
        <div className="flex flex-1 overflow-hidden">
          <Sidebar open={sidebarOpen} onClose={() => setSidebarOpen(false)} />

          <button
            type="button"
            className={`md:hidden fixed inset-0 bg-black/50 z-40 transition-opacity cursor-default ${sidebarOpen ? "opacity-100" : "opacity-0 pointer-events-none"}`}
            onClick={() => setSidebarOpen(false)}
            aria-hidden={!sidebarOpen}
            tabIndex={sidebarOpen ? 0 : -1}
            aria-label="Fechar menu lateral"
          />

          {/*
            Só aplica translate enquanto o menu está aberto. Qualquer transform/translate
            (inclusive translate-x-0, que no Tailwind v4 vira `translate: 0 0`) transforma o
            <main> no containing block dos elementos `position: fixed` lá dentro — e aí todos
            os modais/overlays (fixed inset-0) passavam a se ancorar no topo do conteúdo
            rolado em vez da tela, abrindo fora da área visível no celular.
          */}
          <main
            className={`
              flex-1 overflow-y-auto
              transition-[translate] duration-300
              ${sidebarOpen ? "max-md:translate-x-64" : ""}
            `}
            aria-label="Conteúdo principal"
          >
            {children}
          </main>
        </div>
      </div>
    </AuthGuard>
  );
}
