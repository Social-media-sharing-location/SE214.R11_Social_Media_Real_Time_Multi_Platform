import type { Metadata } from "next";
import { PlaceDiscovery } from "@/components/place-discovery";

export const metadata: Metadata = {
  title: "Places · VibeSocial",
};

export default function PlacesDiscoveryRoute() {
  return <PlaceDiscovery />;
}
