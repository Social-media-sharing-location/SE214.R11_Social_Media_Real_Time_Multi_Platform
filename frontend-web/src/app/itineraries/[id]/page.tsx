import type { Metadata } from "next";
import { SavedItineraryDetail } from "@/components/itineraries/saved-itinerary";
import { decodeRoute } from "@/lib/route";

export const metadata: Metadata = { title: "Lịch trình của bạn · VibeSocial" };

export default async function ItineraryPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <SavedItineraryDetail id={decodeRoute(id)} />;
}
