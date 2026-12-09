// A trimmed ECharts: only what a price chart uses. The full echarts.min.js is about 1 MB; the
// app ships this to every phone, so the unused chart types and components are left out.
import * as echarts from "echarts/core";
import { CandlestickChart, BarChart, LineChart, ScatterChart } from "echarts/charts";
import {
  GridComponent,
  TooltipComponent,
  DataZoomComponent,
  MarkLineComponent,
  MarkPointComponent,
  MarkAreaComponent,
  AxisPointerComponent,
  GraphicComponent
} from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";

echarts.use([
  CandlestickChart, BarChart, LineChart, ScatterChart,
  GridComponent, TooltipComponent, DataZoomComponent, MarkLineComponent, MarkPointComponent,
  MarkAreaComponent, AxisPointerComponent, GraphicComponent, CanvasRenderer
]);

export * from "echarts/core";
