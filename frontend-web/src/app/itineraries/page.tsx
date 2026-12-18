import type { Metadata } from "next";
import { SavedItineraries } from "@/components/itineraries/saved-itineraries";

export const metadata: Metadata = { title: "Lịch trình của bạn · VibeSocial" };

export default function ItinerariesPage() {
  return <SavedItineraries />;
}
