import type { Metadata } from "next";
import { AssistantPage } from "@/components/assistant/assistant-page";
import { SavedPlacesProvider } from "@/components/discovery/saved-places";

export const metadata: Metadata = { title: "Trợ lý AI · VibeSocial" };

export default function AssistantRoute() {
  return <SavedPlacesProvider><AssistantPage /></SavedPlacesProvider>;
}
