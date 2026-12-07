import type { Metadata } from "next";
import { ForYouRecommendations } from "@/components/for-you-recommendations";

export const metadata: Metadata = {
  title: "Khám phá cho bạn · VibeSocial",
};

// The client loads recommendations and bookmarks, then opens taste details on demand.
export default function ForYouRoute() {
  return <ForYouRecommendations />;
}
